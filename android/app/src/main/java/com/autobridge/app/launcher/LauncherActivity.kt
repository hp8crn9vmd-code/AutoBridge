package com.autobridge.app.launcher

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.autobridge.app.AppLocale
import com.autobridge.app.AppLog
import com.autobridge.app.desktop.DesktopAppCatalog
import com.autobridge.app.dex.DesktopKeys
import com.autobridge.app.dex.DexState

/**
 * The AutoBridge Desktop home screen (Compose) on the HU virtual display. Launched only on that display,
 * opens nothing on the phone and does not become the phone's home app.
 * API 30+ (display, insetsController): the activity starts only in Desktop mode, which is available from Android 13.
 */
@SuppressLint("NewApi")
class LauncherActivity : ComponentActivity() {
    private val main = Handler(Looper.getMainLooper())
    private var connected by mutableStateOf(false)
    private var visible = false
    private var ownershipDeadline = 0L

    private val awaitOwnership = object : Runnable {
        override fun run() {
            if (!visible || isDestroyed) return
            when {
                ownsDisplay() -> connected = true
                currentDisplayId() <= 0 || SystemClock.elapsedRealtime() >= ownershipDeadline -> finish()
                else -> main.postDelayed(this, 100)
            }
        }
    }

    /** Phone lock during a session: the log shows what happened to the screen and whether the desktop holds the keyguard. */
    private val screenEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked
            AppLog.i("SCREEN ${intent.action?.substringAfterLast('.')} keyguard=$locked дисплей=${currentDisplayId()} " +
                "активность=${if (visible) "видна" else "не видна"} подключён=$connected", false)
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocale.wrap(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Shell may launch this Activity before the connector receives start()'s display ID.
        // Render a neutral first frame; reveal the launcher only after the client confirms ownership.
        if (currentDisplayId() <= 0) { finish(); return }
        AppLog.init(this)
        // The desktop stays on screen when the phone locks (the display itself is not locked: ALWAYS_UNLOCKED).
        setShowWhenLocked(true)
        ContextCompat.registerReceiver(this, screenEvents, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        LauncherModel.init(this)
        LauncherActions.startRouteCatcher(applicationContext) // phone task polling lives while the activity lives (onDestroy stops it)
        routeCatcher = true
        ForeignActions.reload(this, currentDisplayId(), goHome = false) // straight into the third-party launcher, if one is selected
        // child windows live with the HU display density
        val dpi = resources.displayMetrics.densityDpi.coerceIn(96, 1280)
        LauncherModel.densityDpi = dpi
        EmbedHost.densityDpi = dpi
        EmbedHost.appContext = applicationContext
        window.setDecorFitsSystemWindows(false)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            // Back inside the launcher must not close it and leave the video surface empty.
            override fun handleOnBackPressed() { LauncherActions.hardwareBack() }
        })
        setContent { LauncherRoot(connected) }
        DesktopKeys.sink = LauncherKnob // the knob and HU NAVI/MUSIC/HOME come here, not via inject into the window (ADR 0024)
        DesktopKeys.rail = LauncherKnob // a swipe on the HU screen hides the rail (ADR 0062)
    }

    /**
     * HU HOME and a launcher change in the phone settings arrive here (both via showDesktop): the choice from DexPrefs is re-read
     * and in third-party launcher mode "Home" is performed.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (currentDisplayId() <= 0) return
        AppLog.i("LAUNCHER onNewIntent: HOME или смена лаунчера", false)
        ForeignActions.reload(this, currentDisplayId(), goHome = true)
    }

    override fun onResume() {
        super.onResume()
        if (currentDisplayId() <= 0) { finish(); return }
        ForeignActions.reload(this, currentDisplayId(), goHome = false) // "Home" only on onNewIntent, otherwise every return to the screen would reset the launcher
        visible = true
        connected = ownsDisplay()
        LauncherKnob.resumed(this)
        val wb = if (android.os.Build.VERSION.SDK_INT >= 30)
            runCatching { windowManager.currentWindowMetrics.bounds.flattenToString() }.getOrNull() else null
        AppLog.i("LAUNCHER активность на экране, дисплей=${currentDisplayId()} окно=$wb multiWindow=$isInMultiWindowMode", false)
        LauncherModel.reloadCatalog() // an app may have been installed or removed while running
        window.insetsController?.apply {
            hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        ownershipDeadline = SystemClock.elapsedRealtime() + 10_000L
        main.removeCallbacks(awaitOwnership)
        main.post(awaitOwnership)
    }

    override fun onPause() {
        AppLog.i("LAUNCHER активность ушла с экрана (onPause), дисплей=${currentDisplayId()}", false)
        visible = false
        LauncherKnob.paused(this)
        main.removeCallbacks(awaitOwnership)
        super.onPause()
    }

    /** This instance started the route catcher: an early finish() before start does not stop another instance's catcher. */
    private var routeCatcher = false

    override fun onDestroy() {
        if (routeCatcher) com.autobridge.app.dex.PhoneAssistant.stopPhoneWatch()
        runCatching { unregisterReceiver(screenEvents) }
        LauncherKnob.paused(this) // the receiver in DesktopKeys stays: without a live instance it refuses by itself
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun currentDisplayId(): Int = display?.displayId ?: -1
    private fun ownsDisplay(): Boolean = DesktopAppCatalog.ownsDisplay(currentDisplayId(), DexState.displayId)
}
