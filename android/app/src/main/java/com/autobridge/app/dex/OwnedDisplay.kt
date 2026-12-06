package com.autobridge.app.dex

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Binder
import android.view.Display

/** Desktop display: this process's own VirtualDisplay or a VirtualDevice display in the main process (vdm1). */
internal interface OwnedDisplay {
    val display: Display
    fun resize(width: Int, height: Int, density: Int)
    fun release()
    /** ADR 0144: null detaches the display from its consumer without releasing it (its tasks stay). */
    fun setSurface(surface: android.view.Surface?)
}

internal class LocalDisplay(private val virtual: VirtualDisplay) : OwnedDisplay {
    override val display: Display get() = virtual.display
    override fun resize(width: Int, height: Int, density: Int) = virtual.resize(width, height, density)
    override fun release() = virtual.release()
    override fun setSurface(surface: android.view.Surface?) { virtual.surface = surface }
}

/** [owner] is held by the main process: death of this process closes the display there too. */
internal class GatewayDisplay(private val gateway: IDelegatedInputGateway, val id: Int,
    val owner: Binder, displays: DisplayManager) : OwnedDisplay {
    override val display: Display = checkNotNull(displays.getDisplay(id)) { "Экран виртуального устройства не найден" }
    override fun resize(width: Int, height: Int, density: Int) = gateway.resizeDeviceDisplay(id, width, height, density)
    override fun release() = gateway.releaseDeviceDisplay(id)
    override fun setSurface(surface: android.view.Surface?) = gateway.setDeviceDisplaySurface(id, surface)
}
