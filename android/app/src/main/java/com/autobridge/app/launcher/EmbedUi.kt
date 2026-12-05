package com.autobridge.app.launcher

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.delay
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.absoluteOffset
import com.autobridge.app.AppLog
import com.autobridge.app.R
import com.autobridge.app.carapp.CarAppHost
import com.autobridge.app.carapp.CarAreas
import com.autobridge.app.carapp.Box as CarBox
import kotlin.math.roundToInt


/** Ключ «пакет/класс» для запуска пакета: первый вход из каталога лаунчерных приложений. */
private fun keyFor(pkg: String?): String? =
    pkg?.let { p -> LauncherModel.catalog.firstOrNull { it.packageName == p }?.key }

/**
 * Живые окна чужих приложений поверх содержимого. Лежат в корне, а не внутри экранов: TextureView должен пережить
 * уход на главный, иначе текстура умрёт под работающим приложением.
 */
@Composable
fun EmbedLayers() {
    val model = LauncherModel
    val area = model.area
    val areaRect = model.areaRect
    val navKey = keyFor(model.navigatorPkg)

    // навигатор на всю область; в «двух окнах» (ADR 0101) - карта слева, приложение справа
    val split = EmbedSplit.active()
    val halves = if (split && areaRect != null) AppDockLogic.split(areaRect, LocalMetrics.current.spec.g / 2f) else null
    val navTarget = halves?.first ?: areaRect
    LaunchedEffect(navKey, navTarget?.width, navTarget?.height, areaRect?.width, areaRect?.height) {
        EmbedHost.want(EmbedHost.nav, navKey, navTarget?.width?.roundToInt() ?: 0, navTarget?.height?.roundToInt() ?: 0,
            navTarget?.width?.roundToInt() ?: 0, navTarget?.height?.roundToInt() ?: 0)
    }
    // свой хост Car App: поверхность на весь экран, в карточке - её центр 1:1, туда же видимая область навигатора
    val carNav = EmbedHost.nav.carHost
    val navCrop: CarBox? = null
    LaunchedEffect(carNav, navCrop) { if (carNav) CarAppHost.setCrop(navCrop) }
    SideEffect { EmbedHost.navCrop = navCrop }
    // приложение: одно окно на все приложения, смена приложения = launch в тот же дисплей.
    // Плашка-приложение на главном (YouTube или любое из «Слоёв») занимает это же окно размером с плашку: открыть
    // другое приложение - вытеснить его, вернуться на главный - запустить снова (слотов всего два, второй - навигатор).
    val appKey = model.appKey
    val appTarget = halves?.second ?: areaRect
    LaunchedEffect(appKey, appTarget?.width, appTarget?.height) {
        EmbedHost.want(EmbedHost.app, appKey, appTarget?.width?.roundToInt() ?: 0, appTarget?.height?.roundToInt() ?: 0)
    }
    LaunchedEffect(area) {
        when (area) {
            Area.Navigator -> EmbedHost.refresh(EmbedHost.nav)
            is Area.App -> EmbedHost.refresh(EmbedHost.app)
            else -> Unit
        }
    }

    val navShown = navKey != null && (area == Area.Navigator || split)
    // без подписи приложения в углу: в 2:1/1:2 она закрывала кнопки навигатора (крестик Яндекс Карт)
    // плашка навигатора живая, как плашка-приложение: касания идут в карту, на весь экран - кнопкой навигации
    // на рейке или шайбой (Егор 11.11, h1045)
    EmbedLayer(EmbedHost.nav, navTarget, shown = navShown, interactive = true,
        rounded = area != Area.Navigator, background = LocalPalette.current.mapBg,
        starting = stringResource(R.string.l_nav_starting), onCardTap = null,
        crop = navCrop, buffer = if (carNav && navTarget != null) navTarget.width.roundToInt() to navTarget.height.roundToInt() else null)
    if (appKey != null) {
        val label = model.starting ?: ""
        EmbedLayer(EmbedHost.app, appTarget, shown = area is Area.App || split, interactive = true, rounded = false, background = LocalPalette.current.bgSolid,
            starting = stringResource(R.string.l_starting, label), onCardTap = null)
    }

    // панель Алисы: у рейки (слева; в RTL справа), на всю высоту, шириной 0,8 высоты; с другой стороны затемнение, тап по нему закрывает
    val assistOpen = model.assistantOpen
    // Gemini окна не занимает: открывается клавишей помощника на экране телефона (LauncherActions.voiceOnly)
    val aliceKey = remember(assistOpen) { if (assistOpen && !LauncherActions.gemini()) LauncherActions.aliceKey() else null }
    val rtl = localeRtl()
    val aliceRect = areaRect?.let {
        val w = (it.height * 0.8f).roundToInt()
        if (rtl) Rect(it.right - w, it.top, it.right, it.bottom) else Rect(it.left, it.top, it.left + w, it.bottom)
    }
    LaunchedEffect(aliceKey, aliceRect?.width, aliceRect?.height) {
        if (aliceKey != null && aliceRect != null) {
            val w = aliceRect.width.roundToInt()
            val h = aliceRect.height.roundToInt()
            AppLog.i("ASSIST панель ${w}x$h, окно $aliceKey", false)
            EmbedHost.want(EmbedHost.alice, aliceKey, w, h)
        } else EmbedHost.want(EmbedHost.alice, null, 0, 0)
    }
    val aliceHidden = model.assistantHidden
    if (assistOpen && !aliceHidden && aliceRect != null) {
        // слой лежит в Ltr-корне: padding(start) и width - от левого края экрана
        val scrim = if (rtl) {
            val widthDp = with(LocalDensity.current) { aliceRect.left.roundToInt().toDp() }
            Modifier.fillMaxHeight().width(widthDp)
        } else {
            val startDp = with(LocalDensity.current) { aliceRect.right.roundToInt().toDp() }
            Modifier.fillMaxSize().padding(start = startDp)
        }
        Pressable(scrim.background(Color(0xAA000000)),
            onTap = { LauncherActions.closeAssistant("тап по затемнению") }) {}
    }
    // слой живёт и после закрытия (как у приложения): TextureView должен пережить панель
    var aliceUsed by remember { mutableStateOf(false) }
    if (assistOpen) aliceUsed = true
    if (aliceUsed) {
        EmbedLayer(EmbedHost.alice, aliceRect, shown = assistOpen && !aliceHidden, interactive = true, rounded = false,
            background = LocalPalette.current.bgSolid, starting = stringResource(R.string.l_alice_starting), onCardTap = null,
            hidden = assistOpen && aliceHidden)
    }
}

private val OFFSCREEN = IntOffset(-100_000, -100_000)

@Composable
internal fun EmbedLayer(
    slot: EmbedSlot, target: Rect?, shown: Boolean, interactive: Boolean, rounded: Boolean, background: Color,
    starting: String, onCardTap: (() -> Unit)?,
    /** Буфер текстуры [buffer] (px) больше окна: показать его часть [crop] 1:1; crop null - буфер на всё окно. */
    crop: CarBox? = null, buffer: Pair<Int, Int>? = null,
    /**
     * Дисплей живёт без показа (скрытая Алиса): окно 1x1 px в углу. За экраном TextureView не рисуется и не отдаёт
     * SurfaceTexture, дочерний дисплей не создаётся (стенд 07.11: слот завис в CONNECTING).
     */
    hidden: Boolean = false,
) {
    var last by remember(slot) { mutableStateOf<Rect?>(null) }
    if (target != null) last = target
    val rect = last ?: return
    val m = LocalMetrics.current
    val density = LocalDensity.current
    SideEffect { slot.interactive = shown && interactive }
    val status = slot.status
    if (shown && status == EmbedStatus.READY && slot === EmbedHost.app) {
        LaunchedEffect(Unit) { LauncherModel.launchLock.finish(); LauncherModel.starting = null }
    }
    val shape = RoundedCornerShape(if (rounded) m.dp(m.spec.radius) else m.dp(0))
    val w = with(density) { rect.width.roundToInt().toDp() }
    val h = with(density) { rect.height.roundToInt().toDp() }
    // Скрытый слой уводим за экран: AndroidView в Compose забирает касания в своих границах даже с INVISIBLE,
    // и спрятанная карточка навигатора глушила стрелки «Все приложения». Сам TextureView при этом живёт.
    val onePx = with(density) { 1.toDp() }
    Box(
        Modifier.absoluteOffset { when { shown -> IntOffset(rect.left.roundToInt(), rect.top.roundToInt()); hidden -> IntOffset.Zero; else -> OFFSCREEN } }
            .size(if (hidden && !shown) onePx else w, if (hidden && !shown) onePx else h).clip(shape),
    ) {
        // textureGen: кнопка перезапуска просит новый TextureView (свежая текстура без старого продюсера)
        androidx.compose.runtime.key(slot.textureGen) { AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = true
                    EmbedHost.adoptable(slot)?.let { runCatching { setSurfaceTexture(it) } }
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) = EmbedHost.textureAvailable(slot, st)
                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                        // текстура принадлежит слоту: под ней работает продюсер дочернего дисплея
                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = synchronized(slot.lock) { slot.texture !== st }
                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                    }
                    setOnTouchListener { v, ev ->
                        if (!slot.interactive) false else { EmbedHost.touch(slot, ev, v.width, v.height); true }
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = { v ->
                v.visibility = if (shown || hidden) android.view.View.VISIBLE else android.view.View.INVISIBLE
                // TextureView растягивает буфер на окно; матрица возвращает масштаб 1:1 и сдвигает на вырезку
                val b = buffer
                v.setTransform(if (crop == null || b == null) null else android.graphics.Matrix().apply {
                    setScale(b.first / crop.width.toFloat(), b.second / crop.height.toFloat())
                    postTranslate(-crop.left.toFloat(), -crop.top.toFloat())
                })
            },
        ) }
        if (shown) {
            if (status != EmbedStatus.READY) {
                Box(Modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (status == EmbedStatus.FAILED) {
                            Pressable(Modifier.fillMaxSize(), onTap = { EmbedHost.retry(slot) }) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Txt(stringResource(R.string.l_nav_failed), m.spec.f2, color = Pal.SEC2, maxLines = 3, align = TextAlign.Center)
                                }
                            }
                        } else Txt(starting, if (rounded) m.spec.fs else m.spec.f1, color = Pal.SEC2, weight = FontWeight.Medium,
                            maxLines = 2, align = TextAlign.Center)
                    }
                }
            } else if (onCardTap != null && !interactive) {
                // карточка навигатора: тап разворачивает окно, касания в приложение не идут
                Pressable(Modifier.fillMaxSize(), onTap = onCardTap) {}
            }
        }
    }
}

/** Область под встроенным приложением: слой рисуется поверх, здесь только фон. */
@Composable
fun EmbedAreaBackdrop() {
    Box(Modifier.fillMaxSize().background(LocalPalette.current.bgSolid))
}
