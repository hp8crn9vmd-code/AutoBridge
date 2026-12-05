package com.autobridge.app.link

/**
 * ADR 0121: USB-сессия закрылась ошибкой чтения/записи, а кабель на месте (аксессуар в списке, разрешение есть) -
 * открыть аксессуар снова, не дожидаясь нового USB_ACCESSORY_ATTACHED, которого без переподключения ГУ не будет.
 * Не больше [DELAYS_MS].size попыток подряд; сессия, прожившая [STABLE_MS], возвращает бюджет. Только главная нить.
 */
class UsbReopenPolicy(private val now: () -> Long) {
    private var used = 0
    private var startedAt = 0L

    fun sessionStarted() { startedAt = now() }

    /** Кабель вынут физически или Стоп: следующее подключение начинается с полного бюджета. */
    fun reset() { used = 0; startedAt = 0L }

    /** Через сколько мс пробовать снова; null - не пробовать. */
    fun onClosed(stopRequested: Boolean, physicallyDetached: Boolean): Long? {
        if (startedAt != 0L && now() - startedAt >= STABLE_MS) used = 0
        startedAt = 0L
        if (stopRequested || physicallyDetached || used >= DELAYS_MS.size) return null
        return DELAYS_MS[used++]
    }

    /** Момент попытки: сессии ещё нет, кабель и разрешение на месте. */
    fun shouldFire(stopRequested: Boolean, physicallyDetached: Boolean, sessionActive: Boolean, accessoryReady: Boolean) =
        !stopRequested && !physicallyDetached && !sessionActive && accessoryReady

    companion object {
        val DELAYS_MS = longArrayOf(1_500, 4_000, 10_000)
        const val STABLE_MS = 20_000L
    }
}
