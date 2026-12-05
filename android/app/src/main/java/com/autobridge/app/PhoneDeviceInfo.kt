package com.autobridge.app

import android.os.Build

/** The phone's MD_INFO for the head unit (stage 3 of the plan, ADR 0104): moved from CarLifeSession unchanged. */
internal object PhoneDeviceInfo {
    fun read(): DeviceInfo {
        // SDK_INT >= 33: as in 8.6.7 we lie "29"/29
        val (sdk, sdkInt) = DeviceInfo.reportedSdk(Build.VERSION.SDK_INT)
        return DeviceInfo(
            os = "Android",
            board = Build.BOARD,
            bootloader = Build.BOOTLOADER,
            brand = Build.BRAND,
            cpuAbi = Build.SUPPORTED_ABIS.getOrElse(0) { "" },
            cpuAbi2 = Build.SUPPORTED_ABIS.getOrElse(1) { "" },
            device = Build.DEVICE,
            display = Build.DISPLAY,
            fingerprint = Build.FINGERPRINT,
            hardware = Build.HARDWARE,
            host = Build.HOST,
            cid = Build.ID,
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            product = Build.PRODUCT,
            serial = "unknown",
            codename = Build.VERSION.CODENAME,
            incremental = Build.VERSION.INCREMENTAL,
            release = Build.VERSION.RELEASE,
            sdk = sdk,
            sdkInt = sdkInt,
            btaddress = "unknown", // the BT address is not available to us; Baidu sends "unknown" if it did not get one
            carlifeVersion = Handshake.MD_VERSION,
            carlifeType = Handshake.MD_TYPE_CARLIFE_APP,
        )
    }
}
