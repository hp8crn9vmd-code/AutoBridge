package com.autobridge.app.report

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.autobridge.app.AppLog
import com.autobridge.app.ui.LogShare
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Upload settings (a separate prefs file, never in a report or the log). The token is typed in by the developer on
 * their own phone; nothing is built into the APK (ADR 0146).
 */
class ReportUploadPrefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("report_upload", Context.MODE_PRIVATE)

    var repo: String
        get() = sp.getString("repo", null) ?: DEFAULT_REPO
        set(v) = sp.edit().putString("repo", v.trim()).remove("configError").apply()

    var token: String
        get() = sp.getString("token", "") ?: ""
        set(v) = sp.edit().putString("token", v.trim()).remove("configError").apply()

    /** Set after a 401/403/404: uploads pause until the repository or token is changed. */
    var configError: Boolean
        get() = sp.getBoolean("configError", false)
        set(v) = sp.edit().putBoolean("configError", v).apply()

    /** Last result for the developer screen: `<epoch ms> <text>`. */
    var lastResult: String
        get() = sp.getString("lastResult", "") ?: ""
        set(v) = sp.edit().putString("lastResult", v).apply()

    /** A random id per install: tells two phones of one model apart in the reports repository without naming anyone. */
    val installId: String
        get() = sp.getString("installId", null) ?: UUID.randomUUID().toString().replace("-", "").take(8).also {
            sp.edit().putString("installId", it).apply()
        }

    val enabled: Boolean
        get() = ReportUploadLogic.parseRepo(repo) != null && ReportUploadLogic.tokenLooksValid(token)

    fun clear() = sp.edit().remove("repo").remove("token").remove("configError").apply()

    companion object {
        /** The project's private reports repository; only the token has to be typed in. */
        const val DEFAULT_REPO = "hp8crn9vmd-code/AutoBridgeReport"
    }
}

/**
 * After every CarLife session the report zip (device info, the last [ReportUploadLogic.LOGS_PER_UPLOAD] logs, session
 * summaries) is queued in filesDir/report-outbox and sent with the GitHub contents API. A failed send stays queued and
 * goes out at the next session end or app start. One background thread; nothing runs when the upload is not set up.
 */
object ReportUpload {
    private const val API = "https://api.github.com"
    private const val SETTLE_MS = 3_000L

    @Volatile private var app: Context? = null
    private val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "report-upload").apply { isDaemon = true } }

    /** Called with the log's init (every process start that opens the log): sends whatever is still queued. */
    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext ?: ctx
        worker.schedule({ flush("start") }, 20, TimeUnit.SECONDS)
    }

    /** Session closed: wait a moment so its last lines reach the file, then queue a zip and send the queue. */
    fun onSessionEnd(reason: String) {
        val ctx = app ?: return
        if (!ReportUploadPrefs(ctx).enabled) return
        worker.schedule({
            try {
                enqueue(ctx)
            } catch (e: Exception) {
                AppLog.e("REPORT zip not built", e)
            }
            flush("session end: $reason")
        }, SETTLE_MS, TimeUnit.MILLISECONDS)
    }

    /** "Upload now" on the developer screen: a fresh zip of the current log even without a session. */
    fun uploadNow(ctx: Context) {
        app = app ?: (ctx.applicationContext ?: ctx)
        val c = app!!
        worker.execute {
            try {
                enqueue(c)
            } catch (e: Exception) {
                AppLog.e("REPORT zip not built", e)
            }
            ReportUploadPrefs(c).configError = false
            flush("manual")
        }
    }

    fun outbox(ctx: Context): File = File(ctx.filesDir, "report-outbox")

    fun queued(ctx: Context): Int = outbox(ctx).listFiles { f -> f.name.endsWith(".zip") }?.size ?: 0

    private fun enqueue(ctx: Context) {
        val dir = outbox(ctx)
        LogShare.buildZip(ctx, dir, clean = false, maxLogs = ReportUploadLogic.LOGS_PER_UPLOAD)
        val names = dir.list()?.filter { it.endsWith(".zip") } ?: emptyList()
        for (n in ReportUploadLogic.prune(names)) File(dir, n).delete()
    }

    private fun flush(why: String) {
        val ctx = app ?: return
        val prefs = ReportUploadPrefs(ctx)
        if (!prefs.enabled || prefs.configError) return
        val repo = ReportUploadLogic.parseRepo(prefs.repo) ?: return
        val files = outbox(ctx).listFiles { f -> f.name.endsWith(".zip") }?.sortedBy { it.name } ?: return
        if (files.isEmpty()) return
        AppLog.i("REPORT upload: ${files.size} queued ($why)", ui = false)
        for (f in files) {
            val outcome = try {
                send(ctx, repo, prefs.token, f)
            } catch (e: IOException) {
                AppLog.i("REPORT upload: network error ${e.javaClass.simpleName}, kept in the queue", ui = false)
                ReportUploadLogic.Outcome.RETRY
            }
            when (outcome) {
                ReportUploadLogic.Outcome.DONE, ReportUploadLogic.Outcome.ALREADY_THERE -> {
                    f.delete()
                    prefs.lastResult = "${System.currentTimeMillis()} ok ${f.name}"
                }
                ReportUploadLogic.Outcome.CONFIG -> {
                    prefs.configError = true
                    prefs.lastResult = "${System.currentTimeMillis()} config"
                    return
                }
                ReportUploadLogic.Outcome.RETRY -> {
                    prefs.lastResult = "${System.currentTimeMillis()} retry"
                    return
                }
            }
        }
    }

    private fun send(ctx: Context, repo: ReportUploadLogic.Repo, token: String, f: File): ReportUploadLogic.Outcome {
        val version = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) {
            "unknown"
        }
        val stamp = f.name.removePrefix("headswap-").removeSuffix(".zip")
        val path = ReportUploadLogic.path(version, stamp, Build.MODEL, ReportUploadPrefs(ctx).installId)
        val prefix = ReportUploadLogic.bodyPrefix("Report $version ${Build.MANUFACTURER} ${Build.MODEL}").toByteArray(Charsets.UTF_8)
        val suffix = ReportUploadLogic.BODY_SUFFIX.toByteArray(Charsets.UTF_8)
        val total = prefix.size + ReportUploadLogic.base64Length(f.length()) + suffix.size
        val url = "$API/repos/${repo.owner}/${repo.name}/contents/$path"
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            connectTimeout = 15_000
            readTimeout = 60_000
            doOutput = true
            setFixedLengthStreamingMode(total)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", "AutoBridge/$version (Android ${Build.VERSION.RELEASE})")
        }
        try {
            c.outputStream.use { out ->
                out.write(prefix)
                // wrap() keeps the stream open until closed; closing it writes the padding but must not close `out`
                val b64 = Base64.getEncoder().wrap(object : java.io.FilterOutputStream(out) {
                    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                    override fun close() = flush()
                })
                f.inputStream().use { it.copyTo(b64, 64 * 1024) }
                b64.close()
                out.write(suffix)
            }
            val code = c.responseCode
            val outcome = ReportUploadLogic.outcome(code, c.getHeaderField("X-RateLimit-Remaining"))
            AppLog.i("REPORT upload ${f.name} (${f.length() / 1024} KiB) -> HTTP $code $outcome", ui = false)
            return outcome
        } finally {
            c.disconnect()
        }
    }
}
