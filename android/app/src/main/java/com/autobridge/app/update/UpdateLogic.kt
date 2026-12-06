package com.autobridge.app.update

/**
 * Pure update logic without Android: GitHub releases, version comparison, APK choice, when to check.
 * Release: tag vX.Y.Z, file autobridge-X.Y.Z.apk; "latest" is decided by GitHub itself (not a draft and not a pre-release).
 */
object UpdateLogic {
    const val REPO = "hp8crn9vmd-code/AutoBridge"
    const val API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    /** Fallback if the API did not answer 200 (limit of 60 requests an hour per IP): a redirect to the tag page. */
    const val PAGE_LATEST = "https://github.com/$REPO/releases/latest"

    /** Auto-check at most once every 6 hours; after a failure, retry in an hour. */
    const val CHECK_INTERVAL_MS = 6 * 3600_000L
    const val RETRY_MS = 3600_000L

    private const val MAX_NOTES = 1500

    /** The found release; size = -1 and sha256 = null if only the tag is known (fallback). */
    data class Release(
        val version: String,
        val tag: String,
        val apkUrl: String,
        val size: Long,
        val sha256: String?,
        val notes: String,
        val page: String,
    )

    data class Asset(val name: String, val url: String, val size: Long, val digest: String?)

    /** "v1.1.10", "1.1.10", "1.1.10-cx5test1" -> [1, 1, 10]; no leading digits - null. */
    fun parseVersion(s: String): List<Int>? {
        val m = Regex("""^[vV]?(\d+(?:\.\d+)*)""").find(s.trim()) ?: return null
        return m.groupValues[1].split('.').map { it.toIntOrNull() ?: return null }
    }

    /** remote is newer than local; missing parts = 0 (1.2 == 1.2.0), the test-build suffix is ignored. */
    fun isNewer(remote: String, local: String): Boolean {
        val r = parseVersion(remote) ?: return false
        val l = parseVersion(local) ?: return false
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    fun versionFromTag(tag: String): String = tag.trim().removePrefix("v").removePrefix("V")

    /** The release APK: autobridge-<version>.apk, otherwise the only .apk among the files. */
    fun pickApk(assets: List<Asset>, version: String): Asset? =
        assets.firstOrNull { it.name.equals("autobridge-$version.apk", ignoreCase = true) }
            ?: assets.filter { it.name.endsWith(".apk", ignoreCase = true) }.singleOrNull()

    /** GitHub release file digest "sha256:<hex>" -> lower-case hex; other algorithms - null. */
    fun sha256(digest: String?): String? {
        val d = digest?.trim() ?: return null
        if (!d.startsWith("sha256:", ignoreCase = true)) return null
        return d.substring(7).lowercase().takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    /** CI publishes `sha256sum` output next to the APK: `<apk>.sha256` (ADR 0132). */
    fun checksumUrl(apkUrl: String) = "$apkUrl.sha256"

    /** `sha256sum` line "<hex>  autobridge-X.apk" -> lower-case hex; anything else - null. */
    fun sumFromFile(text: String?): String? {
        val first = text?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.lowercase() ?: return null
        return first.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    /**
     * The downloaded APK is signed by the installed app's key (ADR 0132). [installed] - current signers of the installed
     * app, [signers] - the APK's current signers, [history] - its rotation history (empty for several signers).
     * A rotated key is accepted when the APK's history contains the installed key.
     */
    fun sameSigner(installed: Set<String>, signers: Set<String>, history: Set<String>): Boolean {
        if (installed.isEmpty() || signers.isEmpty()) return false
        return signers == installed || (installed.size == 1 && installed.first() in history)
    }

    /** Redirect Location .../releases/tag/v1.1.10 -> "v1.1.10". */
    fun tagFromLocation(location: String?): String? =
        location?.substringAfter("/releases/tag/", "")?.substringBefore('?')?.substringBefore('#')?.takeIf { it.isNotBlank() }

    fun assetUrl(tag: String, version: String) = "https://github.com/$REPO/releases/download/$tag/autobridge-$version.apk"

    fun tagPage(tag: String) = "https://github.com/$REPO/releases/tag/$tag"

    /** Release description for the dialog: without \r and extra blank lines, no longer than MAX_NOTES. */
    fun notes(body: String?): String {
        val t = (body ?: "").replace("\r", "").replace(Regex("\n{3,}"), "\n\n").trim()
        return if (t.length > MAX_NOTES) t.take(MAX_NOTES).trimEnd() + "…" else t
    }

    /** Whether auto-check is due: it is on and [CHECK_INTERVAL_MS] has passed since the last one (clock set back - also due). */
    /** Opening the updates section re-asks GitHub at most this often (no manual «check» button any more). */
    const val SECTION_RECHECK_MS = 10 * 60 * 1000L

    fun shouldCheck(enabled: Boolean, lastCheckMs: Long, nowMs: Long): Boolean =
        enabled && (nowMs - lastCheckMs >= CHECK_INTERVAL_MS || nowMs < lastCheckMs)
}
