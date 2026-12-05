package com.autobridge.app.dex;

/** Pure rules for starting the VirtualDevice shell host (stage B): command and argument parsing, no external shell input. */
public final class VdmHostPolicy {
    public static final int MIN_SDK = 37;
    /** Android 16 on various vendors puts the desktop display to sleep together with the phone screen (h1091 Samsung, h1541 vivo). */
    public static final int OPT_IN_SDK = 36;

    /** Whether the host can be enabled manually ("For developers"): any phone on Android 16. */
    public static boolean optInAvailable(int sdk) {
        return sdk == OPT_IN_SDK;
    }

    /** Whether the VirtualDevice shell host is needed: Android 17 everywhere, Android 16 only by the manual toggle. */
    public static boolean supported(int sdk, boolean enabled) {
        return sdk >= MIN_SDK || (enabled && optInAvailable(sdk));
    }
    public static final String ENTRY = ManualAccessPolicy.DEX_CLASS_PACKAGE + ".VdmHostMain";
    public static final String LOG = "/data/local/tmp/headswap-vdm-host.log";

    private VdmHostPolicy() { }

    public static String startCommand(String apkPath, String packageName, int appPid) {
        ManualAccessPolicy.requireApkPath(apkPath);
        ManualAccessPolicy.requirePackage(packageName);
        if (appPid <= 1) throw new IllegalArgumentException("Некорректный PID приложения");
        return "rm -f " + LOG + "; CLASSPATH='" + apkPath + "' /system/bin/setsid /system/bin/nohup /system/bin/app_process / " + ENTRY
            + " --package " + packageName + " --pid " + appPid + " </dev/null >" + LOG + " 2>&1 &";
    }

    /**
     * h1007: on Android 13–15 software input (injectInputEvent) is blocked while the phone screen is off; input from
     * a real device to an enabled HU display passes. A host touchscreen via /dev/uinput, which is available only to uid 2000.
     */
    public static final int UINPUT_MIN_SDK = 33;
    public static final int UINPUT_MAX_SDK = 35;
    public static final String UINPUT_ENTRY = ManualAccessPolicy.DEX_CLASS_PACKAGE + ".UinputHostMain";
    public static final String UINPUT_LOG = "/data/local/tmp/headswap-uinput-host.log";
    /** The system uinput command: its Device class opens /dev/uinput with any bus (the JSON allows only usb/bluetooth). */
    public static final String UINPUT_JAR = "/system/framework/uinput.jar";

    public static boolean uinputSdk(int sdk) { return sdk >= UINPUT_MIN_SDK && sdk <= UINPUT_MAX_SDK; }

    public static String uinputStartCommand(String apkPath, String packageName, int appPid) {
        ManualAccessPolicy.requireApkPath(apkPath);
        ManualAccessPolicy.requirePackage(packageName);
        if (appPid <= 1) throw new IllegalArgumentException("Некорректный PID приложения");
        return "rm -f " + UINPUT_LOG + "; CLASSPATH='" + apkPath + "' /system/bin/setsid /system/bin/nohup /system/bin/app_process / "
            + UINPUT_ENTRY + " --package " + packageName + " --pid " + appPid + " </dev/null >" + UINPUT_LOG + " 2>&1 &";
    }

    public static final class Args {
        public final String packageName;
        public final int appPid;
        Args(String packageName, int appPid) { this.packageName = packageName; this.appPid = appPid; }

        public static Args parse(String[] args) {
            String pkg = null; int pid = 0;
            for (int n = 0; n < args.length; n++) {
                if ("--package".equals(args[n]) && n + 1 < args.length && pkg == null) pkg = args[++n];
                else if ("--pid".equals(args[n]) && n + 1 < args.length && pid == 0) pid = Integer.parseInt(args[++n]);
                else throw new IllegalArgumentException("Неизвестный параметр: " + args[n]);
            }
            ManualAccessPolicy.requirePackage(pkg);
            if (pid <= 1) throw new IllegalArgumentException("Не указан --pid");
            return new Args(pkg, pid);
        }
    }
}
