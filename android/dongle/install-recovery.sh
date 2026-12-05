#!/system/bin/sh
# Headswap dongle: placed in /system/etc/install-recovery.sh (init runs it as root at boot,
# the flash_recovery service). Gives the app direct access to the USB accessory and turns on accessory mode:
# the host sees the stick as 18D1:2D01, the HU does not need the AOA handshake.
chmod 666 /dev/usb_accessory
# the app turns the gadget on/off: the HU sees the stick only once the phone is connected
chmod 666 /sys/class/android_usb/android0/enable
setprop persist.sys.usb.config accessory,adb
setprop sys.usb.config accessory,adb
sleep 1
# Until the phone connects, the HU does not see the stick (Vezel says hello right away and waits ~100 ms for a reply)
echo 0 > /sys/class/android_usb/android0/enable
# Rockchip OTG: 0 auto, 1 host, 2 device (the "Connect to PC" checkbox). After boot it is sometimes 1 - keep it at 2.
for i in 1 2 3 4 5 6 7 8 9 10 11 12; do
    echo 2 > /sys/bus/platform/drivers/usb20_otg/force_usb_mode
    sleep 5
done &
# Wi-Fi power saving is kept off all the time: with it the phone's hotspot holds packets for the stick
# until the beacon, the HU reply was delayed by ~250 ms (13.11). On reconnecting to the hotspot the driver turns it on again.
while true; do
    iwconfig wlan0 power off >/dev/null 2>&1
    sleep 5
done &
# do not exit: otherwise init may kill the process group together with the background loops
wait
