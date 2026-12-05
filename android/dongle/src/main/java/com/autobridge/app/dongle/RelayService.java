package com.autobridge.app.dongle;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbAccessory;
import android.hardware.usb.UsbManager;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;

import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Relay "HU over USB (AOA) ↔ AutoBridge over Wi-Fi".
 *
 * The HU sees the stick as a CarLife phone. The accessory stream goes over one TCP socket to the phone
 * (AutoBridge listens on port {@link #PHONE_PORT} in "Dongle" mode). The phone runs a hotspot,
 * the stick is connected to it, so the phone's address = the DHCP gateway.
 *
 * HU → phone: raw bytes as they came. Phone → HU: in frames [chan u32][len u32] + body,
 * the header in a separate write, the body in chunks ≤ 16384, like Wire.writeSequence in AutoBridge (ADR 0009):
 * some HUs are sensitive to USB transfer boundaries, and TCP erases them.
 */
public class RelayService extends Service {
    static final int PHONE_PORT = 7250;
    private static final int CHUNK = 16384;
    private static final int MAX_FRAME = 64 * 1024 * 1024;
    private static final java.io.File DEV_ACCESSORY = new java.io.File("/dev/usb_accessory");

    private WifiManager.WifiLock wifiLock;
    private PowerManager.WakeLock wakeLock;
    private volatile Thread relay;
    private volatile boolean silentReplugDone;

    @Override
    public void onCreate() {
        super.onCreate();
        Log.init(this);
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        // FULL_HIGH_PERF turns off Wi-Fi power saving: with it ping wandered up to 1.2 s
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "dongle");
        wifiLock.setReferenceCounted(false);
        wifiLock.acquire();
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dongle");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
        Log.i("сервис создан, wifi high-perf, wakelock");
        startMonitor();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        UsbAccessory acc = intent == null ? null : (UsbAccessory) intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY);
        UsbManager usb = (UsbManager) getSystemService(Context.USB_SERVICE);
        if (acc == null) {
            UsbAccessory[] list = usb.getAccessoryList();
            if (list != null && list.length > 0 && usb.hasPermission(list[0])) acc = list[0];
        }
        if (relay != null && relay.isAlive()) {
            Log.i("ретранслятор уже работает");
        } else if (acc != null) {
            final UsbAccessory a = acc;
            relay = new Thread(() -> runRelay(usb, a), "relay");
            relay.start();
        } else if (DEV_ACCESSORY.canRead() && DEV_ACCESSORY.canWrite()) {
            relay = new Thread(this::runDirectLoop, "relay-dev");
            relay.start();
        } else {
            Log.i("старт без аксессуара, жду ГУ (" + DEV_ACCESSORY + " недоступен)");
        }
        return START_STICKY;
    }

    /**
     * Direct mode: the stick boots with sys.usb.config=accessory,adb (18D1:2D01), the HU does no handshake,
     * the framework does not see the accessory. We read /dev/usb_accessory ourselves (install-recovery.sh sets permissions 666).
     * Reading blocks until the host configures the device; the phone is called only after the first bytes from the HU.
     */
    private void runDirectLoop() {
        Log.i("прямой режим " + DEV_ACCESSORY);
        while (true) {
            java.io.RandomAccessFile dev = null;
            FileInputStream usbIn = null;
            FileOutputStream usbOut = null;
            Socket sock = null;
            boolean gotHu = false;
            try {
                // While there is no phone, the HU does not see the stick (USB gadget off). Vezel says hello at the moment
                // of connection and waits ~100 ms for a reply: on 13.11 it gave up while the stick was booting and reaching the phone.
                // So the phone first, then USB.
                if (!"0".equals(readSys(USB_ENABLE))) {
                    try { writeSys(USB_ENABLE, "0"); Log.i("USB выключен до подключения телефона"); } catch (IOException ignored) { }
                }
                sock = connectPhone();
                if (sock == null) throw new IOException("нет телефона");
                writeSys(USB_ENABLE, "1");
                Log.i("телефон на связи — USB включён, ждём ГУ");
                // The driver allows only one open (open_excl), so one fd for reading and writing
                dev = new java.io.RandomAccessFile(DEV_ACCESSORY, "rw");
                usbIn = new FileInputStream(dev.getFD());
                usbOut = new FileOutputStream(dev.getFD());
                OutputStream net = sock.getOutputStream();
                final Socket s = sock;
                final FileOutputStream out = usbOut;
                new Thread(() -> pumpDown(s, out), "down").start();
                byte[] buf = new byte[CHUNK];
                // A read opened before the host connects may hang forever on the old gadget state
                // (close() from another thread does not wake it on 4.1). The HU talks right after connecting and sends a heartbeat,
                // so the host is connected (CONFIGURED), and after 3 s of silence we toggle USB: the kernel aborts the read,
                // the HU reconnects and starts over.
                final boolean[] gotFirst = {false};
                Thread watchdog = new Thread(() -> {
                    while (true) {
                        try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
                        synchronized (gotFirst) { if (gotFirst[0]) return; }
                        // Once per silence episode: if the host stays silent after that too (a PC without the bridge), wait silently,
                        // otherwise USB is toggled in a loop
                        if (!silentReplugDone && "CONFIGURED".equals(readSys(USB_STATE))) {
                            silentReplugDone = true;
                            Log.i("хост подключён, но молчит 3 с — передёргиваю USB (один раз)");
                            replugUsb();
                        }
                    }
                }, "first-read");
                watchdog.start();
                int n;
                try {
                    n = usbIn.read(buf);
                } finally {
                    synchronized (gotFirst) { gotFirst[0] = true; }
                    watchdog.interrupt();
                }
                if (n <= 0) throw new IOException("ГУ: пустое первое чтение " + n);
                gotHu = true;
                silentReplugDone = false;
                Log.i("ГУ заговорило, первые " + n + " Б: " + hex(buf, Math.min(n, 32)));
                net.write(buf, 0, n);
                upBytes.addAndGet(n);
                pumpUp(usbIn, net);
            } catch (IOException e) {
                Log.i("прямой режим: " + e.getMessage());
            } finally {
                closeQuietly(sock);
                try { if (usbIn != null) usbIn.close(); } catch (IOException ignored) { }
                try { if (usbOut != null) usbOut.close(); } catch (IOException ignored) { }
                try { if (dev != null) dev.close(); } catch (IOException ignored) { }
                // No separate toggle is needed: at the start of the next round USB is turned off until the phone is there,
                // the HU sees an "unplugged cable" and then starts the session over
                if (gotHu) Log.i("сессия с ГУ кончилась, USB выключаю до нового подключения телефона");
            }
            try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
        }
    }

    private void runRelay(UsbManager usb, UsbAccessory acc) {
        Log.i("аксессуар " + acc.getManufacturer() + " / " + acc.getModel() + " / " + acc.getVersion());
        ParcelFileDescriptor pfd = usb.openAccessory(acc);
        if (pfd == null) {
            Log.i("openAccessory вернул null (нет разрешения?)");
            return;
        }
        Socket sock = null;
        try {
            sock = connectPhone();
            if (sock == null) return;
            FileInputStream usbIn = new FileInputStream(pfd.getFileDescriptor());
            FileOutputStream usbOut = new FileOutputStream(pfd.getFileDescriptor());
            final Socket s = sock;
            Thread down = new Thread(() -> pumpDown(s, usbOut), "down");
            down.start();
            pumpUp(usbIn, s.getOutputStream());
        } catch (IOException e) {
            Log.i("ошибка: " + e);
        } finally {
            closeQuietly(sock);
            try { pfd.close(); } catch (IOException ignored) { }
            Log.i("ретранслятор остановлен");
        }
    }

    /** Waiting for the phone: the hotspot gateway, port PHONE_PORT. While the accessory is alive, try once a second for up to a minute. */
    private Socket connectPhone() {
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        for (int attempt = 1; attempt <= 60; attempt++) {
            int gw = wm.getDhcpInfo() == null ? 0 : wm.getDhcpInfo().gateway;
            if (gw != 0) {
                String host = (gw & 0xff) + "." + ((gw >> 8) & 0xff) + "." + ((gw >> 16) & 0xff) + "." + ((gw >>> 24) & 0xff);
                Socket s = new Socket();
                try {
                    s.setTcpNoDelay(true);
                    s.setReceiveBufferSize(128 * 1024);
                    s.setSendBufferSize(128 * 1024);
                    s.connect(new InetSocketAddress(host, PHONE_PORT), 2000);
                    Log.i("телефон " + host + ":" + PHONE_PORT + " подключён с попытки " + attempt);
                    return s;
                } catch (IOException e) {
                    closeQuietly(s);
                    if (attempt == 1 || attempt % 10 == 0) Log.i("телефон " + host + " не отвечает: " + e.getMessage());
                }
            } else if (attempt == 1 || attempt % 10 == 0) {
                Log.i("нет шлюза Wi-Fi, стик не в сети телефона");
            }
            try { Thread.sleep(1000); } catch (InterruptedException e) { return null; }
        }
        Log.i("телефон так и не ответил");
        return null;
    }

    /** HU → phone, raw bytes. 16384 buffer: smaller reads from the accessory fd lose data on old Android. */
    private void pumpUp(InputStream usbIn, OutputStream net) throws IOException {
        byte[] buf = new byte[CHUNK];
        long total = 0;
        while (true) {
            int n = usbIn.read(buf);
            if (n < 0) { Log.i("ГУ: EOF, передано вверх " + total + " Б"); return; }
            if (n == 0) continue;
            net.write(buf, 0, n);
            total += n;
            upBytes.addAndGet(n);
        }
    }

    /** Phone → HU, in frames: the header separately, the body in chunks ≤ 16384. */
    private void pumpDown(Socket s, OutputStream usbOut) {
        long frames = 0;
        try {
            DataInputStream in = new DataInputStream(s.getInputStream());
            byte[] head = new byte[8];
            byte[] body = new byte[CHUNK];
            while (true) {
                in.readFully(head);
                int len = ((head[4] & 0xff) << 24) | ((head[5] & 0xff) << 16) | ((head[6] & 0xff) << 8) | (head[7] & 0xff);
                if (len < 0 || len > MAX_FRAME) throw new IOException("кривая длина кадра " + len);
                long t0 = android.os.SystemClock.uptimeMillis();
                usbOut.write(head);
                int left = len;
                while (left > 0) {
                    int n = Math.min(left, CHUNK);
                    in.readFully(body, 0, n);
                    usbOut.write(body, 0, n);
                    left -= n;
                }
                long dt = android.os.SystemClock.uptimeMillis() - t0;
                if (dt > maxWriteMs.get()) maxWriteMs.set(dt);
                if (frames < 8) {
                    int chan = ((head[0] & 0xff) << 24) | ((head[1] & 0xff) << 16) | ((head[2] & 0xff) << 8) | (head[3] & 0xff);
                    Log.i("вниз кадр #" + frames + ": канал " + chan + ", " + len + " Б, запись в USB " + dt + " мс");
                }
                frames++;
                downFrames.incrementAndGet();
                downBytes.addAndGet(8 + len);
            }
        } catch (IOException e) {
            Log.i("вниз остановлено после " + frames + " кадров: " + e);
        } finally {
            // Break both the socket and the USB side: pumpUp exits on the error
            closeQuietly(s);
            try { usbOut.close(); } catch (IOException ignored) { }
        }
    }

    private static final java.io.File USB_ENABLE = new java.io.File("/sys/class/android_usb/android0/enable");
    private static final java.io.File USB_FUNCTIONS = new java.io.File("/sys/class/android_usb/android0/functions");

    // Counters for the log: HU→phone bytes, phone→HU bytes and frames, the longest USB write
    private static final java.util.concurrent.atomic.AtomicLong upBytes = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong downBytes = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong downFrames = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong maxWriteMs = new java.util.concurrent.atomic.AtomicLong();

    /** Every 0.5 s check the USB state (log changes), every 5 s the traffic if there was any. */
    private void startMonitor() {
        Thread t = new Thread(() -> {
            String lastUsb = "";
            long lastUp = 0, lastDown = 0, tick = 0;
            while (true) {
                String usb = readSys(USB_STATE) + " en=" + readSys(USB_ENABLE) + " fn=" + readSys(USB_FUNCTIONS);
                if (!usb.equals(lastUsb)) { Log.i("USB: " + usb); lastUsb = usb; }
                if (++tick % 10 == 0) {
                    long up = upBytes.get(), down = downBytes.get();
                    if (up != lastUp || down != lastDown) {
                        Log.i("трафик 5 с: ГУ→тел " + (up - lastUp) + " Б, тел→ГУ " + (down - lastDown) + " Б, кадров вниз всего "
                                + downFrames.get() + ", макс запись в USB " + maxWriteMs.getAndSet(0) + " мс");
                        lastUp = up; lastDown = down;
                    }
                }
                android.os.SystemClock.sleep(500);
            }
        }, "monitor");
        t.setDaemon(true);
        t.start();
    }

    /** Turn the USB gadget off for a second: the host sees a disconnect and starts the session from scratch on return. */
    private static void replugUsb() {
        try {
            writeSys(USB_ENABLE, "0");
            // sleep without interruption: the gadget must never be left turned off under any circumstances
            android.os.SystemClock.sleep(1000);
        } catch (IOException e) {
            Log.i("не вышло выключить USB: " + e);
        } finally {
            try {
                writeSys(USB_ENABLE, "1");
                Log.i("USB передёрнут: ГУ начнёт сессию заново");
            } catch (IOException e) {
                Log.i("не вышло включить USB обратно: " + e);
            }
        }
    }

    private static final java.io.File USB_STATE = new java.io.File("/sys/class/android_usb/android0/state");

    private static String hex(byte[] b, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(String.format("%02X ", b[i] & 0xff));
        return sb.toString().trim();
    }

    private static String readSys(java.io.File f) {
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f));
            try { String s = r.readLine(); return s == null ? "" : s.trim(); } finally { r.close(); }
        } catch (IOException e) {
            return "";
        }
    }

    private static void writeSys(java.io.File f, String v) throws IOException {
        FileOutputStream o = new FileOutputStream(f);
        try { o.write(v.getBytes()); } finally { o.close(); }
    }

    private static void closeQuietly(Socket s) {
        if (s == null) return;
        try { s.close(); } catch (IOException ignored) { }
    }

    @Override
    public void onDestroy() {
        Log.i("сервис уничтожен");
        if (wifiLock != null) wifiLock.release();
        if (wakeLock != null) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
