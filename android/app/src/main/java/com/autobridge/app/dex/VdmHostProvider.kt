package com.autobridge.app.dex

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/**
 * The point through which the shell host [VdmHostMain] hands its binder to the main process (like ShizukuProvider).
 * Accepts only uid 2000; the host itself is started by the activation launcher, which verified our process via /proc.
 */
class VdmHostProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != VdmDesktop.METHOD && method != VdmDesktop.METHOD_REPORT && method != UinputTouch.METHOD) return null
        if (Binder.getCallingUid() != VdmDesktop.SHELL_UID) throw SecurityException("Только shell-хост AutoBridge")
        if (method == VdmDesktop.METHOD_REPORT) { VdmHostLink.report(extras); return Bundle() }
        if (method == UinputTouch.METHOD) return UinputTouch.accept(checkNotNull(context), extras)
        val context = checkNotNull(context)
        return VdmHostLink.accept(context, extras)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
