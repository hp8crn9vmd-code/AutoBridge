package com.autobridge.app.dex;

import android.view.Surface;

/**
 * A shell process (uid 2000) that holds a VirtualDevice (stage B, Android 17): the desktop display in its own group.
 * Only the uid of the app the host gave this binder to may call it.
 */
interface IVdmHost {
    /** One-line summary of the host start: SDK, uid, binding, errors. */
    String status();
    /** Display id or -1; the reason for refusal is in lastError(). */
    int createDisplay(in Surface surface, String name, int width, int height, int density, int flags);
    void resizeDisplay(int displayId, int width, int height, int density);
    void releaseDisplay(int displayId);
    /** The display's displayGroupId as the host sees it, -1 if not read. */
    int displayGroup(int displayId);
    String lastError();
    /** Park (null) or re-attach a display's Surface without releasing the display: its tasks stay (ADR 0144). */
    void setDisplaySurface(int displayId, in Surface surface);
}
