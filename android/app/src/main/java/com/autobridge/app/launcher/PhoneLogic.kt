package com.autobridge.app.launcher


enum class CallType {
    INCOMING, OUTGOING, MISSED, OTHER;

    companion object {
        /** CallLog.Calls.TYPE: 1 incoming, 2 outgoing, 3 missed, 5 rejected (incoming for the HU). */
        fun fromLog(type: Int): CallType = when (type) {
            1, 5 -> INCOMING
            2 -> OUTGOING
            3 -> MISSED
            else -> OTHER
        }
    }
}

data class CallRecord(val number: String, val name: String?, val type: CallType, val timeMs: Long) {
    val title: String get() = name?.takeIf { it.isNotBlank() } ?: number
}

data class ContactRecord(val id: Long, val name: String, val number: String)

/** Call state from TelephonyManager: CALL_STATE_IDLE/RINGING/OFFHOOK. */
object CallState { const val IDLE = 0; const val RINGING = 1; const val OFFHOOK = 2 }

/** Like in a MediaSession: a custom action with a "like" name or icon (Yandex Music, Spotify, YT Music). */
object MusicLogic {
    data class Action(val id: String, val name: String)

    private val LIKE = listOf("like", "love", "heart", "favorite", "favourite", "thumb", "нрав", "люб", "избран", "أعجبني", "مفضلة", "j'aime", "j’aime", "favori", "coup de cœur", "喜欢", "收藏", "红心")
    private val UNLIKE = listOf("unlike", "unfavorite", "unfavourite", "remove", "убрать", "удалить", "إزالة", "حذف", "retirer", "supprimer", "取消")
    private val DISLIKE = listOf("dislike", "дизлайк", "не нрав", "لم يعجبني", "n'aime pas", "n’aime pas", "不喜欢")

    /** The "like" action among custom actions, if the player provides it. */
    fun findLike(actions: List<Action>): Action? = actions.firstOrNull { isLike(it) }

    fun isLike(a: Action): Boolean {
        val s = "${a.id} ${a.name}".lowercase()
        if (DISLIKE.any { it in s }) return false
        return LIKE.any { it in s }
    }

    /** The action is already on (the heart is filled): by a name like unlike / "remove from favorites". */
    fun isLiked(a: Action): Boolean {
        val s = "${a.id} ${a.name}".lowercase()
        return UNLIKE.any { it in s }
    }

    /**
     * Fraction played 0..1 from PlaybackState: the position at [updatedAt] plus the time elapsed since, while playing.
     * null - the player did not provide a duration or position (then no bar).
     */
    fun progress(position: Long, updatedAt: Long, speed: Float, playing: Boolean, duration: Long, now: Long): Float? {
        if (duration <= 0 || position < 0) return null
        val pos = if (playing) position + ((now - updatedAt) * speed).toLong() else position
        return (pos.toFloat() / duration).coerceIn(0f, 1f)
    }

    /**
     * Session pick: a playing one (the selected player first among playing ones), otherwise the selected player, otherwise the first.
     * [chosenOnly] (music card with a player chosen on the chip): only the chosen one's session, others (even playing ones) do not take
     * the card - no session of its own, null, and Play launches the chosen one. Otherwise after a Telegram voice message or a call
     * in Teams, Play and the artwork led there (trips 16-17.11, the owner: "Play always calls the chosen one").
     */
    fun <T> pickSession(sessions: List<T>, pkgOf: (T) -> String, playing: (T) -> Boolean, preferred: String?,
                        chosenOnly: Boolean = false, chip: Set<String> = emptySet()): T? {
        if (chosenOnly) {
            // another chip player started playing (Yandex Music started on the phone) - the card is its, the card switches the choice
            val own = sessions.filter { pkgOf(it) == preferred }
            return own.firstOrNull(playing) ?: sessions.firstOrNull { playing(it) && pkgOf(it) in chip } ?: own.firstOrNull()
        }
        val live = sessions.filter(playing)
        return live.firstOrNull { pkgOf(it) == preferred } ?: live.firstOrNull()
            ?: sessions.firstOrNull { pkgOf(it) == preferred }
            ?: sessions.firstOrNull()
    }
}
