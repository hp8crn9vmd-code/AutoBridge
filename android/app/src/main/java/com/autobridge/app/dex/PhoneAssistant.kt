package com.autobridge.app.dex

import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import com.autobridge.app.AppLog

/**
 * Voice button on the wheel in desktop mode: Alice on the desktop display.
 *
 * Yandex exposes Alice as a regular activity via ASSIST (AssistantActivityAlias), it can be opened right on our
 * display (setLaunchDisplayId) - stand 05.11: "Hi, I'm Alice" on the HU, without moving tasks.
 * Gemini cannot be opened this way: the window is only on the phone screen and closes when it turns off (ADR 0026).
 */
object PhoneAssistant {
    /** "Yandex with Alice", then "Yandex Start" (old package name). */
    private val ALICE_PACKAGES = listOf("com.yandex.searchapp", "ru.yandex.searchplugin")

    const val MANAGE_ACTIVITY_TASKS = "android.permission.MANAGE_ACTIVITY_TASKS"
    const val REMOVE_TASKS = "android.permission.REMOVE_TASKS"
    private const val PULL_MS = 4000L
    private const val WATCH_MS = 10 * 60_000L
    @Volatile private var watcher: Thread? = null
    @Volatile private var watchGen = 0

    /**
     * While the Alice panel is open ([stopWatch] or [WATCH_MS]):
     * - the first [PULL_MS]: Yandex, selected as the default assistant, opens itself via the chain AssistantActivityAlias ->
     *   MainActivity -> YandexBrowserMainActivity, and the last one goes to the phone screen (stand 05.11). Task [pkg]
     *   on the phone is moved to [displayId] (the desktop panel);
     * - all the time: another app's task on [displayId] (Alice opened Navigator with a route) - to [onForeign],
     *   once per task, on the worker thread.
     * Main process: MANAGE_ACTIVITY_TASKS from activation, hidden API (--no-hidden-api-checks).
     */
    fun watch(ctx: Context, displayId: Int, pkg: String, desktop: Int = -1, before: Set<Int>? = null,
        onForeign: (android.app.ActivityManager.RunningTaskInfo) -> Unit) {
        // Gemini is not moved: with the phone screen off it looks for a built-in second screen, does not count ours and
        // closes the session without an answer (Google log "Main display is OFF", stand 07.11). Its pill stays on the phone.
        val gemini = pkg == EmbeddedDisplayPolicy.GEMINI_PACKAGE
        val pullMs = if (gemini) 0L else PULL_MS
        if (displayId <= 0) { AppLog.i("ASSIST дочерний дисплей Алисы неизвестен"); return }
        if (ctx.checkSelfPermission(MANAGE_ACTIVITY_TASKS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            AppLog.i("ASSIST нет MANAGE_ACTIVITY_TASKS: если Яндекс уйдёт на телефон, в панель не вернётся (повторите активацию)")
        }
        val gen = ++watchGen
        watcher = Thread({
            val am = ctx.getSystemService(android.app.ActivityManager::class.java)
            val start = android.os.SystemClock.elapsedRealtime()
            val moved = HashMap<Int, Int>()
            val reported = HashSet<Int>()
            val own = setOf(displayId, desktop).filter { it > 0 }.toSet()
            val skipped = HashSet<Int>()
            while (gen == watchGen && android.os.SystemClock.elapsedRealtime() - start < WATCH_MS) {
                val elapsed = android.os.SystemClock.elapsedRealtime() - start
                val pulling = elapsed < pullMs
                @Suppress("DEPRECATION")
                val tasks = runCatching { am.getRunningTasks(30) }.getOrDefault(emptyList())
                for (t in tasks) {
                    val top = t.topActivity?.packageName ?: continue
                    val display = FrameworkTaskIdentityReader.read(t)?.displayId
                    // the assistant's own new task (wherever it went): AutoBridge's, may be closed or moved later
                    if (top == pkg && before != null && t.taskId !in before) TaskOwnership.claim(t.taskId)
                    if (pulling && top == pkg && display == TaskOwnership.PHONE && !TaskOwnership.mayTouch(t.taskId, display, own, before) &&
                        skipped.add(t.taskId)) AppLog.i("ASSIST задача ${t.taskId} $pkg на телефоне открыта пользователем: не переношу (ADR 0127)")
                    if (display == displayId && top != pkg && reported.add(t.taskId)) {
                        AppLog.i("ASSIST на панели Алисы открылось $top (задача ${t.taskId}): ${t.baseIntent.action} ${t.baseIntent.dataString}")
                        runCatching { onForeign(t) }.onFailure { AppLog.i("ASSIST разбор $top: ${it.javaClass.simpleName}: ${it.message}") }
                    }
                }
                // not only from the phone: an old Yandex task after the panel closed lived under the launcher on the desktop
                // display, and Alice went into it (trip 05.11, wm_task_moved at 491)
                if (pulling) pull(tasks, pkg, displayId, null, moved, start, "ASSIST") { TaskOwnership.mayTouch(it.taskId, it.display, own, before) }
                android.os.SystemClock.sleep(if (pulling) 40 else 250)
            }
        }, "assist-watch").apply { isDaemon = true; start() }
    }

    private const val APP_PULL_MS = 8000L
    @Volatile private var appGen = 0

    /**
     * App slot: an app with a splash on vivo A16 brings its main activity up on the desktop display over the launcher, the launcher
     * pauses and the rail cannot be restored (h1635, ADR 0084). For [APP_PULL_MS] after launch we move [pkg] tasks from the desktop
     * display [desktop] into the window ([child] - its display, -1 - window closed). Nothing is pulled from the phone or other displays.
     * While [state] (the slot's taskState) is not 2, the package tasks are logged three times: a new one from the splash or an old one on the desktop.
     * The next slot launch replaces the previous catcher. Main process, its own thread, like [watch].
     */
    fun pullBackApp(ctx: Context, desktop: Int, pkg: String, child: () -> Int, state: () -> Int) {
        if (desktop <= 0 || pkg == ctx.packageName) return
        val gen = ++appGen
        Thread({
            val am = ctx.getSystemService(android.app.ActivityManager::class.java)
            val start = android.os.SystemClock.elapsedRealtime()
            val moved = HashMap<Int, Int>()
            val diag = ArrayDeque(listOf(100L, 1000L, 3000L))
            while (gen == appGen) {
                val elapsed = android.os.SystemClock.elapsedRealtime() - start
                val target = child()
                if (elapsed >= APP_PULL_MS || target <= 0) break
                @Suppress("DEPRECATION")
                val tasks = runCatching { am.getRunningTasks(30) }.getOrDefault(emptyList())
                if (diag.isNotEmpty() && elapsed >= diag.first()) {
                    diag.removeFirst()
                    if (state() != 2) logPkgTasks(tasks, pkg, elapsed)
                }
                pull(tasks, pkg, target, desktop, moved, start, "EMBED app: возврат $pkg") {
                    TaskOwnership.mayTouch(it.taskId, it.display, setOf(desktop, target))
                }
                android.os.SystemClock.sleep(40)
            }
        }, "app-pullback").apply { isDaemon = true; start() }
    }

    /** Tasks of [pkg] (by top or base activity) from all displays: they show where the window on the desktop came from. */
    private fun logPkgTasks(tasks: List<android.app.ActivityManager.RunningTaskInfo>, pkg: String, ms: Long) {
        val own = tasks.filter { it.topActivity?.packageName == pkg || it.baseActivity?.packageName == pkg }
        if (own.isEmpty()) { AppLog.i("EMBED app: задач $pkg нет (+$ms мс, всего задач ${tasks.size})"); return }
        for (t in own) {
            AppLog.i("EMBED app: задача ${t.taskId} $pkg (+$ms мс) дисплей=${FrameworkTaskIdentityReader.read(t)?.displayId} " +
                "base=${t.baseActivity?.shortClassName} top=${t.topActivity?.shortClassName} видна=${FrameworkTaskIdentityReader.isVisible(t)}")
        }
    }

    /** Move tasks of [pkg] from [from] (null - from anywhere) to [target], logging each: [tag] - line prefix. */
    private fun pull(tasks: List<android.app.ActivityManager.RunningTaskInfo>, pkg: String, target: Int, from: Int?,
        moved: HashMap<Int, Int>, start: Long, tag: String, may: (TaskPullback.Cand) -> Boolean) {
        val cands = tasks.map { TaskPullback.Cand(it.taskId, it.topActivity?.packageName, FrameworkTaskIdentityReader.read(it)?.displayId, it.topActivity?.shortClassName) }
        for (c in TaskPullback.select(cands, pkg, target, from, moved, may)) {
            moved[c.taskId] = (moved[c.taskId] ?: 0) + 1
            val ms = android.os.SystemClock.elapsedRealtime() - start
            runCatching { moveTask(c.taskId, target) }
                .onSuccess { AppLog.i("$tag ${c.cls} задача ${c.taskId} с дисплея ${c.display} -> дисплей $target через $ms мс") }
                .onFailure { AppLog.i("$tag перенос задачи ${c.taskId}: ${it.cause ?: it}") }
        }
    }

    /**
     * Close all tasks on the panel display before releasing it: otherwise Android moves them to the parent
     * desktop display under the launcher, and the next Alice call goes into that old task (trip 05.11).
     */
    fun clearDisplay(ctx: Context, displayId: Int) {
        if (displayId <= 0) return
        val am = ctx.getSystemService(android.app.ActivityManager::class.java)
        @Suppress("DEPRECATION")
        val tasks = runCatching { am.getRunningTasks(30) }.getOrDefault(emptyList())
            .filter { FrameworkTaskIdentityReader.read(it)?.displayId == displayId }
        for (t in tasks) {
            val ok = runCatching {
                val (atm, type) = atm()
                type.getMethod("removeTask", Int::class.javaPrimitiveType).invoke(atm, t.taskId) as? Boolean ?: true
            }.getOrDefault(false)
            AppLog.i("ASSIST панель: задача ${t.taskId} ${t.topActivity?.shortClassName} ${if (ok) "закрыта" else "не закрылась"}")
        }
    }

    /** Task ids now: the "before" of an action, see [TaskOwnership]. */
    fun snapshot(ctx: Context): Set<Int> {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java)
        @Suppress("DEPRECATION")
        return runCatching { am.getRunningTasks(30) }.getOrDefault(emptyList()).map { it.taskId }.toSet()
    }

    /**
     * Gemini: close Google app tasks before launching. Google considers a live Gemini main window (MainActivity)
     * open, and the answer goes into it as text - without the pill, voice and Maps (stand 07.11).
     * Only AutoBridge's tasks ([own] displays, or claimed on the phone): Gemini the user opened on the phone stays (ADR 0127).
     */
    fun clearPackage(ctx: Context, pkg: String, own: Set<Int>) {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java)
        @Suppress("DEPRECATION")
        val tasks = runCatching { am.getRunningTasks(30) }.getOrDefault(emptyList())
            .filter { it.topActivity?.packageName == pkg || it.baseIntent.component?.packageName == pkg }
        for (t in tasks) {
            if (TaskOwnership.mayTouch(t.taskId, FrameworkTaskIdentityReader.read(t)?.displayId, own)) removeTask(t.taskId)
            else AppLog.i("ASSIST задача ${t.taskId} $pkg открыта пользователем: не закрываю (ADR 0127)")
        }
    }

    /**
     * Gemini: close [pkg] on the phone screen (display 0) before the question. Gemini hands the route link to Maps into the live
     * task (START_DELIVERED_TO_TOP), while [watchPhone] sees only new tasks (stand 07.11).
     * Only tasks AutoBridge's earlier answers opened (claimed): the user's Maps or music on the phone stay (ADR 0127).
     */
    fun closePhonePackage(ctx: Context, pkg: String) {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java)
        @Suppress("DEPRECATION")
        runCatching { am.getRunningTasks(30) }.getOrDefault(emptyList())
            .filter { FrameworkTaskIdentityReader.read(it)?.displayId == 0 && it.topActivity?.packageName == pkg }
            .forEach {
                if (TaskOwnership.mayTouch(it.taskId, TaskOwnership.PHONE, emptySet())) removeTask(it.taskId)
                else AppLog.i("ASSIST задача ${it.taskId} $pkg на телефоне открыта пользователем: не закрываю (ADR 0127)")
            }
    }

    /** The Alice panel is closed: [watch] tracking ends on the next step. */
    fun stopWatch() { watchGen++ }

    private fun atm(): Pair<Any, Class<*>> {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "activity_task") as android.os.IBinder
        val atm = checkNotNull(Class.forName("android.app.IActivityTaskManager\$Stub")
            .getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)) { "IActivityTaskManager is null" }
        return atm to Class.forName("android.app.IActivityTaskManager")
    }

    fun moveTask(taskId: Int, displayId: Int) {
        val (atm, type) = atm()
        val m = runCatching { type.getMethod("moveRootTaskToDisplay", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType) }
            .getOrElse { type.getMethod("moveStackToDisplay", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType) }
        m.invoke(atm, taskId, displayId)
    }

    /** Close the task (Navigator that Alice opened in the panel: the route has already gone to the tile). On failure - to the phone screen. */
    fun removeTask(taskId: Int) {
        val ok = runCatching {
            val (atm, type) = atm()
            type.getMethod("removeTask", Int::class.javaPrimitiveType).invoke(atm, taskId) as? Boolean ?: true
        }.onFailure { AppLog.i("ASSIST removeTask $taskId: ${it.cause ?: it}") }.getOrDefault(false)
        if (ok) { AppLog.i("ASSIST задача $taskId закрыта"); return }
        runCatching { moveTask(taskId, 0) }.onSuccess { AppLog.i("ASSIST задача $taskId -> экран телефона") }
    }

    /**
     * Alice opens Navigator via the LaunchActivity trampoline, and it brings up MapActivity with the route in Navigator's old task
     * on the phone screen (stand 05.11: the route hung on the phone). For [ms] we close the [pkg] task if it
     * became the top one on the phone screen: the route has already gone to the tile.
     */
    fun closePhoneTasks(ctx: Context, pkg: String, ms: Long = 3000L, before: Set<Int> = snapshot(ctx)) {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java)
        val start = android.os.SystemClock.elapsedRealtime()
        val closed = HashSet<Int>()
        while (android.os.SystemClock.elapsedRealtime() - start < ms) {
            @Suppress("DEPRECATION")
            val top = runCatching { am.getRunningTasks(30) }.getOrDefault(emptyList())
                .firstOrNull { FrameworkTaskIdentityReader.read(it)?.displayId == 0 }
            if (top != null && top.topActivity?.packageName == pkg && closed.add(top.taskId)) {
                AppLog.i("ASSIST $pkg с маршрутом на экране телефона (задача ${top.taskId}, ${top.topActivity?.shortClassName})")
                // the user's own navigator task got the route: it stays on the phone, the route is already in the car (ADR 0127)
                if (TaskOwnership.mayTouch(top.taskId, TaskOwnership.PHONE, emptySet(), before)) removeTask(top.taskId)
                else AppLog.i("ASSIST задача ${top.taskId} открыта пользователем: не закрываю (ADR 0127)")
            }
            android.os.SystemClock.sleep(100)
        }
    }

    /** Route to [geo] (geo:lat,lon) for navigator [pkg] opened as a window on [displayId]: for Google Maps - guidance right away. */
    fun openRoute(ctx: Context, pkg: String, geo: String, displayId: Int) {
        if (displayId <= 0) { AppLog.i("ASSIST окно навигатора не готово, маршрут не отдан"); return }
        val point = geo.removePrefix("geo:")
        val uri = if (pkg == "com.google.android.apps.maps") "google.navigation:q=$point" else "geo:$point?q=$point"
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()) }
            .onSuccess { AppLog.i("ASSIST маршрут $uri -> $pkg, дисплей $displayId") }
            .onFailure { AppLog.i("ASSIST маршрут $uri -> $pkg: ${it.javaClass.simpleName}: ${it.message}") }
    }

    @Volatile private var phoneGen = 0

    /**
     * Route catcher while the desktop launcher is alive: a new task on the phone screen (display 0) whose baseIntent has
     * a route ([geoFor] not null, e.g. yandexnavi://build_route_on_map from Alice on the phone) - to [onRoute], once
     * per task. Tasks that existed before the start are left alone. [claimNew] true: AutoBridge has just called the assistant,
     * so a new phone task is its answer and is claimed ([TaskOwnership]). The next call replaces the previous catcher. Worker thread.
     */
    fun watchPhone(ctx: Context, geoFor: (String?) -> String?, onRoute: (android.app.ActivityManager.RunningTaskInfo, String) -> Unit,
        onMusic: ((android.app.ActivityManager.RunningTaskInfo) -> Unit)? = null, claimNew: () -> Boolean = { false }) {
        val gen = ++phoneGen
        val known = HashSet<Int>()
        Thread({
            val am = ctx.getSystemService(android.app.ActivityManager::class.java)
            @Suppress("DEPRECATION")
            runCatching { am.getRunningTasks(30) }.getOrDefault(emptyList()).forEach { known.add(it.taskId) }
            AppLog.i("ASSIST ловец маршрутов с телефона запущен")
            while (gen == phoneGen) {
                @Suppress("DEPRECATION")
                val tasks = runCatching { am.getRunningTasks(30) }.getOrDefault(emptyList())
                for (t in tasks) {
                    if (!known.add(t.taskId)) continue
                    if (FrameworkTaskIdentityReader.read(t)?.displayId != 0) continue
                    // a new phone task right after AutoBridge called the assistant is its answer: AutoBridge's (ADR 0127)
                    if (claimNew()) TaskOwnership.claim(t.taskId)
                    if (onMusic != null && youtubeMusicLink(t)) {
                        AppLog.i("ASSIST YouTube Music на телефоне: задача ${t.taskId} ${t.baseIntent.dataString}")
                        runCatching { onMusic(t) }.onFailure { AppLog.i("ASSIST музыка: ${it.javaClass.simpleName}: ${it.message}") }
                        continue
                    }
                    val geo = geoFor(t.baseIntent.dataString)
                    if (geo == null) {
                        // parsing Gemini routes: what Maps actually received
                        if (t.topActivity?.packageName == "com.google.android.apps.maps") {
                            AppLog.i("ASSIST Карты на телефоне без маршрута: ${t.baseIntent.action} ${t.baseIntent.dataString}")
                        }
                        continue
                    }
                    AppLog.i("ASSIST маршрут на телефоне: ${t.topActivity?.packageName} задача ${t.taskId} ${t.baseIntent.dataString}")
                    runCatching { onRoute(t, geo) }.onFailure { AppLog.i("ASSIST маршрут: ${it.javaClass.simpleName}: ${it.message}") }
                }
                android.os.SystemClock.sleep(100)
            }
        }, "assist-phone").apply { isDaemon = true; start() }
    }

    fun stopPhoneWatch() { phoneGen++ }

    const val YOUTUBE_MUSIC = "com.google.android.apps.youtube.music"

    /** Gemini opens YouTube Music on "play music" with a music.youtube.com link (stand 07.11). */
    private fun youtubeMusicLink(t: android.app.ActivityManager.RunningTaskInfo): Boolean {
        val pkg = t.baseIntent.component?.packageName ?: t.topActivity?.packageName
        return pkg == YOUTUBE_MUSIC && t.baseIntent.dataString?.startsWith("https://music.youtube.com") == true
    }

    fun launch(ctx: Context, displayId: Int) {
        if (displayId <= 0) { AppLog.i("ASSIST дисплей рабочего стола не готов"); return }
        val opts = ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
        for (pkg in ALICE_PACKAGES) {
            // without resolveActivity: on Android 11+ it does not see other apps' activities without <queries> in the manifest
            val intent = Intent(Intent.ACTION_ASSIST).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                ctx.startActivity(intent, opts)
                AppLog.i("ASSIST Алиса ($pkg) -> дисплей $displayId")
                return
            } catch (e: ActivityNotFoundException) {
                AppLog.i("ASSIST $pkg не установлен")
            } catch (e: SecurityException) {
                AppLog.i("ASSIST $pkg: запуск на дисплее $displayId запрещён: ${e.message}")
            }
        }
        AppLog.i("ASSIST Алиса не запущена: нужно приложение «Яндекс — с Алисой»")
    }
}
