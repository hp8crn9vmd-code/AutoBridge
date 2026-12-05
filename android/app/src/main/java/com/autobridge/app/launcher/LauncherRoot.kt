package com.autobridge.app.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import com.autobridge.app.BridgeService
import com.autobridge.app.CarLifeState
import com.autobridge.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Корень лаунчера: фон по теме, рейка у начала строки (слева; при арабском языке экран зеркален и рейка справа; кроме
 * полноэкранного YouTube) и область содержимого.
 */
@Composable
fun LauncherRoot(connected: Boolean) {
    val density = LocalDensity.current
    val model = LauncherModel
    // направление языка: до любого Ltr; по нему «Карта слева», окно Алисы и возврат из Ltr (LocaleDir)
    val localeDir = LocalLayoutDirection.current
    LaunchedEffect(Unit) {
        while (true) {
            model.status = withContext(Dispatchers.Default) { StatusReader.read(model.context, model.clock12h, model.dateMdy) }
            // режим фар от ГУ для темы «Авто»
            model.huTheme = CarLifeState.huTheme
            delay(1000)
        }
    }
    // состояние звонка и журнал: на главном потоке (PhoneStateListener берёт Looper потока создания)
    LaunchedEffect(Unit) {
        while (true) {
            PhoneController.tick(model.context)
            delay(1000)
        }
    }
    // «Включать музыку автоматически»: один раз на рабочий стол (новый дисплей = новая сессия), не на каждую рекомпозицию
    LaunchedEffect(connected) {
        if (connected) {
            delay(2000) // первый опрос сессий MusicController
            LauncherActions.autoplay()
        }
    }
    // шайба ГУ двигает фокус Compose этого окна
    val focusManager = LocalFocusManager.current
    DisposableEffect(focusManager) {
        LauncherKnob.attach(focusManager)
        onDispose { LauncherKnob.detach(focusManager) }
    }
    BoxWithConstraints(Modifier.fillMaxSize().knobTouchReset()) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val railSize = model.railSize
        val twelveHour = model.clock12h
        val spec = remember(w, h, railSize, twelveHour) { LauncherSpecs.forSize(w, h, railSize, twelveHour) }
        val metrics = remember(spec, density) { LauncherMetrics(spec, density) }
        // раскладка плашек в портрете своя ([LauncherModel.layout]): флаг ведёт модель, спека у каждого экрана своя
        SideEffect { model.portrait = spec.portrait }
        val pal = model.palette
        CompositionLocalProvider(LocalMetrics provides metrics, LocalAccent provides pal.accent, LocalPalette provides pal,
            LocalLocaleDirection provides localeDir) {
            Box(Modifier.fillMaxSize().launcherBackground(pal)) {
                if (!connected) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Txt(stringResource(R.string.l_connecting), spec.f1, color = Pal.SEC)
                    }
                } else {
                    // старых экранов лаунчера (все приложения, настройки, звонки...) больше нет: туда - значит к часам
                    val area = model.area
                    LaunchedEffect(area) {
                        if (area != Area.Home && area != Area.Navigator && area !is Area.App) model.home()
                    }
                    // небо на весь экран; док у выбранного края (ADR 0118, по умолчанию снизу, ADR 0101), окна приложений
                    // и «два окна» занимают только оставшуюся область (areaRect), док они не закрывают. Край физический: Ltr.
                    val side = model.dockSide
                    val dock = AppDockLogic.geometry(spec.w, spec.h, spec.t, side)
                    val areaBox: @Composable (Modifier) -> Unit = { mod ->
                        Box(mod.onGloballyPositioned { model.areaRect = it.boundsInRoot() }) {
                            if (area == Area.Home) LocaleDir { GlassHome() }
                        }
                    }
                    val strip: @Composable (Modifier) -> Unit = { mod ->
                        Box(mod, contentAlignment = Alignment.Center) { LocaleDir { Dock(dock) } }
                    }
                    Ltr {
                        when (side) {
                            DockSide.BOTTOM -> Column(Modifier.fillMaxSize().skyBackground()) {
                                areaBox(Modifier.weight(1f).fillMaxWidth())
                                strip(Modifier.fillMaxWidth().height(metrics.dp(dock.thickness)))
                            }
                            DockSide.TOP -> Column(Modifier.fillMaxSize().skyBackground()) {
                                strip(Modifier.fillMaxWidth().height(metrics.dp(dock.thickness)))
                                areaBox(Modifier.weight(1f).fillMaxWidth())
                            }
                            DockSide.LEFT -> Row(Modifier.fillMaxSize().skyBackground()) {
                                strip(Modifier.fillMaxHeight().width(metrics.dp(dock.thickness)))
                                areaBox(Modifier.weight(1f).fillMaxHeight())
                            }
                            DockSide.RIGHT -> Row(Modifier.fillMaxSize().skyBackground()) {
                                areaBox(Modifier.weight(1f).fillMaxHeight())
                                strip(Modifier.fillMaxHeight().width(metrics.dp(dock.thickness)))
                            }
                        }
                    }
                    // слои с пиксельными rect-ами (boundsInRoot + absoluteOffset) - физические, внутри Ltr
                    Ltr {
                        Box(Modifier.fillMaxSize()) {
                            EmbedLayers()
                            NavHostOverlay() // шаблоны навигатора на своём хосте Car App - над его картой
                            VoiceTypePill() // голосовой ввод (ADR 0096)
                            AliceVoicePill() // Gemini/помощник: слушаю / думаю / говорю - снизу по центру
                            LocaleDir { CallCard() }
                        }
                    }
                }
            }
        }
    }
}
