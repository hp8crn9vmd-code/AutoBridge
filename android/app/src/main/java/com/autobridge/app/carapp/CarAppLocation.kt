package com.autobridge.app.carapp

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager

/**
 * Location for the Car App Library navigator. Under our host without "Allow all the time" its NavigationService cannot
 * go foreground with the location type, and there is no GPS (stand, h1029): no cursor, the route is not followed.
 */
data class CarAppLocation(val fine: Boolean, val coarse: Boolean, val background: Boolean) {
    /** Line for the session log. */
    fun describe() = "fine=$fine coarse=$coarse фон=$background"

    companion object {
        fun of(ctx: Context, pkg: String): CarAppLocation {
            val pm = ctx.packageManager
            fun granted(p: String) = pm.checkPermission(p, pkg) == PackageManager.PERMISSION_GRANTED
            return CarAppLocation(
                fine = granted(Manifest.permission.ACCESS_FINE_LOCATION),
                coarse = granted(Manifest.permission.ACCESS_COARSE_LOCATION),
                background = granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            )
        }
    }
}
