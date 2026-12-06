// Ported from SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov.
package com.autobridge.app.dex

import android.hardware.display.VirtualDisplay
import android.os.IBinder
import android.view.InputEvent
import android.view.Surface

/** The lease owner is shared; platform access stays behind this interface (the :delegated app process implements it). */
internal interface DesktopRuntimeAccess {
    fun createDisplay(surface: Surface, width: Int, height: Int, density: Int, mode: Int): OwnedDisplay
    fun createChildDisplay(surface: Surface, width: Int, height: Int, density: Int): OwnedDisplay
    fun inject(event: InputEvent, id: Int, actionButton: Int = 0)
    fun childTaskState(id: Int, packageName: String): Int
    /** Task packages of the child screen, newest first; null - Android did not provide them or the screen was not recognized. */
    fun childTaskPackages(id: Int): List<String>?
    /** The child screen app hides the status bar: 1 yes, 0 no, -1 unknown. */
    fun childFullscreen(id: Int, packageName: String): Int
    fun registerParentDisplay(id: Int, token: IBinder, width: Int, height: Int) {}
    fun registerChildDisplay(parentId: Int, id: Int, token: IBinder, width: Int, height: Int) {}
    fun resizeRegisteredDisplay(id: Int, token: IBinder, width: Int, height: Int) {}
    fun unregisterDisplay(id: Int, token: IBinder) {}
    fun launchDesktop(mode: Int, id: Int)
    fun launchChild(parentId: Int, id: Int, packageName: String, className: String)
    /** [packageName]'s launcher copy in profile [userId] on child display [id]: null when started, otherwise the reason. */
    fun launchChildInProfile(parentId: Int, id: Int, packageName: String, userId: Int): String? = "не поддерживается"
}
