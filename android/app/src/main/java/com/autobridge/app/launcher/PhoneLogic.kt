package com.autobridge.app.launcher


enum class CallType {
    INCOMING, OUTGOING, MISSED, OTHER;

    companion object {
        /** CallLog.Calls.TYPE: 1 входящий, 2 исходящий, 3 пропущенный, 5 отклонённый (для ГУ - входящий). */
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

/** Состояние звонка по TelephonyManager: CALL_STATE_IDLE/RINGING/OFFHOOK. */
object CallState { const val IDLE = 0; const val RINGING = 1; const val OFFHOOK = 2 }

/** Лайк в MediaSession: custom action с именем или иконкой «нравится» (Яндекс Музыка, Spotify, YT Music). */
object MusicLogic {
    data class Action(val id: String, val name: String)

    private val LIKE = listOf("like", "love", "heart", "favorite", "favourite", "thumb", "нрав", "люб", "избран", "أعجبني", "مفضلة", "j'aime", "j’aime", "favori", "coup de cœur", "喜欢", "收藏", "红心")
    private val UNLIKE = listOf("unlike", "unfavorite", "unfavourite", "remove", "убрать", "удалить", "إزالة", "حذف", "retirer", "supprimer", "取消")
    private val DISLIKE = listOf("dislike", "дизлайк", "не нрав", "لم يعجبني", "n'aime pas", "n’aime pas", "不喜欢")

    /** Действие «нравится» среди custom actions, если плеер его отдаёт. */
    fun findLike(actions: List<Action>): Action? = actions.firstOrNull { isLike(it) }

    fun isLike(a: Action): Boolean {
        val s = "${a.id} ${a.name}".lowercase()
        if (DISLIKE.any { it in s }) return false
        return LIKE.any { it in s }
    }

    /** Действие уже включено (сердечко закрашено): по имени вида unlike / «убрать из избранного». */
    fun isLiked(a: Action): Boolean {
        val s = "${a.id} ${a.name}".lowercase()
        return UNLIKE.any { it in s }
    }

    /**
     * Доля прослушанного 0..1 из PlaybackState: позиция на момент [updatedAt] плюс прошедшее с тех пор, пока играет.
     * null - плеер не отдал длительность или позицию (тогда полосы нет).
     */
    fun progress(position: Long, updatedAt: Long, speed: Float, playing: Boolean, duration: Long, now: Long): Float? {
        if (duration <= 0 || position < 0) return null
        val pos = if (playing) position + ((now - updatedAt) * speed).toLong() else position
        return (pos.toFloat() / duration).coerceIn(0f, 1f)
    }

    /**
     * Подбор сессии: играющая (выбранный плеер среди играющих первым), иначе выбранный плеер, иначе первая.
     * [chosenOnly] (карточка музыки с выбранным на чипе плеером): только сессия выбранного, чужие (даже играющие) карточку
     * не занимают - нет его сессии, null, и Play запускает выбранный. Иначе после голосового в Telegram или звонка
     * в Teams Play и обложка вели туда (поездки 16-17.11, Егор: «Play всегда вызывает выбранный»).
     */
    fun <T> pickSession(sessions: List<T>, pkgOf: (T) -> String, playing: (T) -> Boolean, preferred: String?,
                        chosenOnly: Boolean = false, chip: Set<String> = emptySet()): T? {
        if (chosenOnly) {
            // заиграл другой плеер с чипа (Я.Музыку включили на телефоне) - карточка его, выбор переключит карточка
            val own = sessions.filter { pkgOf(it) == preferred }
            return own.firstOrNull(playing) ?: sessions.firstOrNull { playing(it) && pkgOf(it) in chip } ?: own.firstOrNull()
        }
        val live = sessions.filter(playing)
        return live.firstOrNull { pkgOf(it) == preferred } ?: live.firstOrNull()
            ?: sessions.firstOrNull { pkgOf(it) == preferred }
            ?: sessions.firstOrNull()
    }
}
