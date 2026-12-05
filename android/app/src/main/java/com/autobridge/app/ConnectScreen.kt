package com.autobridge.app

/**
 * What the car shows while the bridge connects: the AutoBridge icon only. Progress captions («Starting the desktop…»,
 * «waiting for a frame…») stay in the phone log; a caption is drawn only when the driver has to act (unlock the phone,
 * activate, check USB). The service sets [routineTexts] from its resources; a template's part before its first «%»
 * matches the formatted text.
 */
object ConnectScreen {
    @Volatile var routineTexts: List<String> = emptyList()

    fun isRoutine(msg: String): Boolean {
        if (msg.isBlank()) return true
        return routineTexts.any { t ->
            val head = t.substringBefore('%').trimEnd()
            if (head.length == t.length) msg == t else head.length >= 6 && msg.startsWith(head)
        }
    }
}
