package com.autobridge.app.report

/**
 * Automatic report upload to a private GitHub repository (ADR 0146). Pure logic: parsing the repository the developer
 * typed, the file path inside it, the request body around the base64 content and what an HTTP answer means.
 */
object ReportUploadLogic {
    /** Upload queue length: the oldest zips go first when the phone stays offline for many sessions. */
    const val QUEUE_KEEP = 10

    /** Logs per uploaded zip: the current one and the one before it (a session may start in the previous file). */
    const val LOGS_PER_UPLOAD = 2

    private val NAME = Regex("^[A-Za-z0-9._-]{1,100}$")

    data class Repo(val owner: String, val name: String) {
        override fun toString() = "$owner/$name"
    }

    /** `owner/repo`, `github.com/owner/repo` or a full https URL (with or without `.git`); anything else is null. */
    fun parseRepo(raw: String): Repo? {
        var s = raw.trim().removeSuffix("/").removeSuffix(".git")
        s = s.removePrefix("https://").removePrefix("http://").removePrefix("www.").removePrefix("github.com/")
        val parts = s.split('/')
        if (parts.size != 2) return null
        val (owner, name) = parts
        if (!NAME.matches(owner) || !NAME.matches(name) || name == "." || name == "..") return null
        return Repo(owner, name)
    }

    /** A token looks usable: classic `ghp_`, fine-grained `github_pat_` or any long token without spaces. */
    fun tokenLooksValid(t: String): Boolean = t.length >= 20 && t.none { it.isWhitespace() }

    /** One path segment: letters, digits, `._-` only, other characters become `-`, at most [max] characters. */
    fun segment(s: String, max: Int = 40): String =
        s.trim().map { if (it.isLetterOrDigit() && it.code < 128 || it in "._-") it else '-' }
            .joinToString("").replace(Regex("-{2,}"), "-").trim('-').take(max).ifEmpty { "unknown" }

    /**
     * `reports/<version>/<yyyy-MM>/<stamp>-<model>-<install>.zip`: grouped by app version (what the metrics tool
     * compares) and month; the install id tells two phones of the same model apart without naming the owner.
     */
    fun path(version: String, stamp: String, model: String, installId: String): String {
        val month = if (stamp.length >= 6 && stamp.take(6).all { it.isDigit() }) "${stamp.take(4)}-${stamp.substring(4, 6)}" else "unknown"
        return "reports/${segment(version)}/$month/${segment(stamp)}-${segment(model)}-${segment(installId, 8)}.zip"
    }

    /** JSON escaping for the commit message (the only free text in the body). */
    fun jsonString(s: String): String = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c.code < 0x20 -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }

    /** The body is `prefix + base64(zip) + suffix`, streamed; the prefix ends where the base64 starts. */
    fun bodyPrefix(message: String): String = "{\"message\":${jsonString(message)},\"content\":\""

    const val BODY_SUFFIX = "\"}"

    /** Length of unwrapped, padded base64 of [n] bytes. */
    fun base64Length(n: Long): Long = (n + 2) / 3 * 4

    enum class Outcome {
        /** Stored: the zip leaves the queue. */
        DONE,

        /** The same path already exists (a retry after a lost answer): nothing to resend, the zip leaves the queue. */
        ALREADY_THERE,

        /** Token or repository wrong: keep the queue, stop trying until the settings change. */
        CONFIG,

        /** Network, rate limit or server trouble: keep the queue and try at the next session end or app start. */
        RETRY,
    }

    fun outcome(httpCode: Int, rateLimitRemaining: String? = null): Outcome = when {
        httpCode == 200 || httpCode == 201 -> Outcome.DONE
        httpCode == 422 -> Outcome.ALREADY_THERE
        httpCode == 403 && rateLimitRemaining == "0" -> Outcome.RETRY
        httpCode == 429 -> Outcome.RETRY
        httpCode == 401 || httpCode == 403 || httpCode == 404 -> Outcome.CONFIG
        else -> Outcome.RETRY
    }

    /** Queue files (names sort by time) to delete so that at most [keep] newest stay. */
    fun prune(names: List<String>, keep: Int = QUEUE_KEEP): List<String> = names.sortedDescending().drop(keep)
}
