package com.autobridge.app.dex;

/**
 * h1007: a shell process (uid 2000) with a /dev/uinput touchscreen bound to the HU display (Android 13–15).
 * Only the uid of the app the host gave this binder to may call it.
 */
interface IUinputHost {
    /** One-line summary of the host start. */
    String status();
    /** Create (recreate) a touchscreen for the display with axes 0..width-1, 0..height-1; false - the reason is in lastError(). */
    boolean open(int displayId, int width, int height);
    /** Raw evdev events in triples type, code, value. */
    oneway void events(int displayId, in int[] triplets);
    void close(int displayId);
    /** The touchscreen as InputManager sees it: id, enabled or not, display; empty - no device. */
    String describe(int displayId);
    String lastError();
}
