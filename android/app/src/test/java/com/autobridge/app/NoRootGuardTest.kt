package com.autobridge.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ADR 0126: AutoBridge works from user space only. No root (Magisk, su), no boot image or SELinux changes, no firmware,
 * no system uid, no privileged permissions. A new permission must be added to [ALLOWED] on purpose, in a reviewed PR.
 */
class NoRootGuardTest {
    private val appDir: File = run {
        val start = File(System.getProperty("user.dir")!!).absoluteFile
        generateSequence(start) { it.parentFile }
            .flatMap { sequenceOf(it, File(it, "android/app")) }
            .firstOrNull { File(it, "src/main/AndroidManifest.xml").isFile && File(it, "build.gradle.kts").isFile }
            ?: error("android/app not found from $start")
    }

    private fun manifests(): List<File> =
        File(appDir, "src").listFiles().orEmpty().map { File(it, "AndroidManifest.xml") }.filter { it.isFile }

    private val permRe = Regex("""<uses-permission(?:-sdk-23)?\s+[^>]*?android:name="([^"]+)"""", RegexOption.DOT_MATCHES_ALL)

    @Test fun onlyAllowedPermissions() {
        val used = manifests().flatMap { f -> permRe.findAll(f.readText()).map { it.groupValues[1] to f.parentFile.name } }
        val extra = used.filter { it.first !in ALLOWED }
        assertTrue("permissions outside the ADR 0126 allowlist: $extra", extra.isEmpty())
        val privileged = used.filter { it.first in FORBIDDEN }
        assertTrue("privileged permissions: $privileged", privileged.isEmpty())
    }

    @Test fun noSystemIdentity() {
        for (f in manifests()) {
            val t = f.readText()
            for (bad in listOf("android:sharedUserId", "coreApp=", "android:persistent=\"true\"", "android.uid.system")) {
                assertTrue("${f.parentFile.name}/AndroidManifest.xml declares $bad", bad !in t)
            }
        }
    }

    @Test fun noRootCallsInCode() {
        val bad = Regex("""exec\(\s*(arrayOf\()?\s*"su"|"/system/(x)?bin/su"|setenforce|/data/adb/magisk|"magisk"""", RegexOption.IGNORE_CASE)
        val hits = File(appDir, "src/main").walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { bad.containsMatchIn(it.readText()) }
            .map { it.relativeTo(appDir).path }
            .toList()
        assertTrue("root / SELinux calls in: $hits", hits.isEmpty())
    }

    private companion object {
        val ALLOWED = setOf(
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
            "android.permission.FOREGROUND_SERVICE_MICROPHONE",
            "android.permission.INTERNET",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.WAKE_LOCK",
            "android.permission.CHANGE_NETWORK_STATE",
            "android.permission.ACCESS_WIFI_STATE",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.CHANGE_WIFI_STATE",
            "android.permission.ACCESS_LOCAL_NETWORK",
            "android.permission.NEARBY_WIFI_DEVICES",
            "android.permission.BLUETOOTH_CONNECT",
            "android.permission.BLUETOOTH",
            "android.permission.BLUETOOTH_ADMIN",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND",
            "android.permission.REQUEST_COMPANION_RUN_IN_BACKGROUND",
            "android.permission.REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE",
            "android.permission.RECORD_AUDIO",
            "android.permission.READ_PHONE_STATE",
            "android.permission.READ_CALL_LOG",
            "android.permission.READ_CONTACTS",
            "android.permission.CALL_PHONE",
            "android.permission.ANSWER_PHONE_CALLS",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.car.permission.TEMPLATE_RENDERER",
        )

        /** Signature/privileged permissions that only a rooted or system build could hold. */
        val FORBIDDEN = setOf(
            "android.permission.WRITE_SECURE_SETTINGS",
            "android.permission.INSTALL_PACKAGES",
            "android.permission.MANAGE_USB",
            "android.permission.READ_LOGS",
            "android.permission.CAPTURE_VIDEO_OUTPUT",
            "android.permission.CAPTURE_SECURE_VIDEO_OUTPUT",
            "android.permission.INJECT_EVENTS",
            "android.permission.MANAGE_USERS",
            "android.permission.REBOOT",
            "android.permission.RECOVERY",
            "android.permission.DEVICE_POWER",
            "android.permission.MODIFY_PHONE_STATE",
        )
    }
}
