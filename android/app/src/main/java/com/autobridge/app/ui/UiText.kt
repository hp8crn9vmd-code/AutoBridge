package com.autobridge.app.ui

import android.content.Context

/**
 * Text for the user without a Context: a resource + format arguments, or a ready string (e.g. an exception message).
 * Pure logic (HomeLogic, Readiness) returns UiText, the UI or a notification turns it into a string via [get].
 */
sealed class UiText {
    data class Res(val id: Int, val args: List<Any> = emptyList()) : UiText()

    data class Plural(val id: Int, val count: Int, val args: List<Any> = listOf(count)) : UiText()

    data class Raw(val text: String) : UiText()

    fun get(ctx: Context): String = when (this) {
        is Res -> if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args.map { it.resolve(ctx) }.toTypedArray())
        is Plural -> ctx.resources.getQuantityString(id, count, *args.map { it.resolve(ctx) }.toTypedArray())
        is Raw -> text
    }

    companion object {
        fun res(id: Int, vararg args: Any): UiText = Res(id, args.toList())

        fun raw(text: String): UiText = Raw(text)

        /** An argument may itself be UiText: resolved with the same context. */
        private fun Any.resolve(ctx: Context): Any = if (this is UiText) get(ctx) else this
    }
}
