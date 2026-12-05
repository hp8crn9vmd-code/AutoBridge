package com.autobridge.app.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneLogicTest {
    @Test fun callLogTypesMap() {
        assertEquals(CallType.INCOMING, CallType.fromLog(1))
        assertEquals(CallType.OUTGOING, CallType.fromLog(2))
        assertEquals(CallType.MISSED, CallType.fromLog(3))
        assertEquals(CallType.INCOMING, CallType.fromLog(5))
        assertEquals(CallType.OTHER, CallType.fromLog(4))
        assertEquals(CallType.OTHER, CallType.fromLog(6))
    }

    @Test fun likeActionFoundByNameOrId() {
        val acts = listOf(MusicLogic.Action("shuffle", "Перемешать"), MusicLogic.Action("com.x.LIKE", "Нравится"))
        assertEquals("com.x.LIKE", MusicLogic.findLike(acts)?.id)
        assertEquals("heart", MusicLogic.findLike(listOf(MusicLogic.Action("heart", "")))?.id)
        assertEquals("fav", MusicLogic.findLike(listOf(MusicLogic.Action("fav", "В избранное")))?.id)
    }

    @Test fun dislikeIsNotLike() {
        assertNull(MusicLogic.findLike(listOf(MusicLogic.Action("dislike", "Dislike"))))
        assertNull(MusicLogic.findLike(listOf(MusicLogic.Action("repeat", "Повтор"))))
    }

    @Test fun arabicLikeActions() {
        assertEquals("a", MusicLogic.findLike(listOf(MusicLogic.Action("a", "أعجبني")))?.id)
        assertEquals("b", MusicLogic.findLike(listOf(MusicLogic.Action("b", "إضافة إلى المفضلة")))?.id)
        assertNull(MusicLogic.findLike(listOf(MusicLogic.Action("c", "لم يعجبني"))))
        assertTrue(MusicLogic.isLiked(MusicLogic.Action("d", "إزالة من المفضلة")))
        assertTrue(!MusicLogic.isLiked(MusicLogic.Action("e", "أعجبني")))
    }

    @Test fun frenchLikeActions() {
        assertEquals("a", MusicLogic.findLike(listOf(MusicLogic.Action("a", "J’aime")))?.id)
        assertEquals("b", MusicLogic.findLike(listOf(MusicLogic.Action("b", "Ajouter aux favoris")))?.id)
        assertNull(MusicLogic.findLike(listOf(MusicLogic.Action("c", "Je n'aime pas"))))
        assertTrue(MusicLogic.isLiked(MusicLogic.Action("d", "Retirer des favoris")))
        assertTrue(!MusicLogic.isLiked(MusicLogic.Action("e", "J'aime")))
    }

    @Test fun likedStateFromUnlikeName() {
        assertTrue(MusicLogic.isLiked(MusicLogic.Action("unlike", "Unlike")))
        assertTrue(!MusicLogic.isLiked(MusicLogic.Action("like", "Like")))
    }

    @Test fun trackProgress() {
        // paused: the position as is
        assertEquals(0.5f, MusicLogic.progress(30_000, 0, 0f, false, 60_000, 99_999)!!, 1e-4f)
        // playing: +6 s since the mark
        assertEquals(0.6f, MusicLogic.progress(30_000, 1_000, 1f, true, 60_000, 7_000)!!, 1e-4f)
        // ran past the end - clamped at 1
        assertEquals(1f, MusicLogic.progress(59_000, 0, 1f, true, 60_000, 10_000)!!, 1e-4f)
        // no duration or position - no bar
        assertNull(MusicLogic.progress(30_000, 0, 1f, true, 0, 0))
        assertNull(MusicLogic.progress(-1, 0, 1f, true, 60_000, 0))
    }

    @Test fun sessionPickPrefersPlayingThenChosen() {
        data class S(val pkg: String, val playing: Boolean)
        val list = listOf(S("a", false), S("b", true), S("c", false))
        // b is playing, c is selected: show the playing one
        assertEquals("b", MusicLogic.pickSession(list, { it.pkg }, { it.playing }, "c")?.pkg)
        assertEquals("b", MusicLogic.pickSession(list, { it.pkg }, { it.playing }, "zzz")?.pkg)
        // among the playing ones the selected first
        assertEquals("c", MusicLogic.pickSession(listOf(S("b", true), S("c", true)), { it.pkg }, { it.playing }, "c")?.pkg)
        // nothing plays: the selected one
        assertEquals("c", MusicLogic.pickSession(list.map { it.copy(playing = false) }, { it.pkg }, { it.playing }, "c")?.pkg)
        assertEquals("a", MusicLogic.pickSession(list.map { it.copy(playing = false) }, { it.pkg }, { it.playing }, null)?.pkg)
        assertNull(MusicLogic.pickSession(emptyList<S>(), { it.pkg }, { it.playing }, "a"))
    }

    @Test fun chosenPlayerNotReplacedByIdleForeignSession() {
        data class S(val pkg: String, val playing: Boolean)
        val ya = "ru.yandex.music"
        // trips 16-17.11: Yandex Music not running, Telegram and Teams sessions paused - the card took them
        val idle = listOf(S("org.telegram.messenger", false), S("com.microsoft.teams", false))
        assertNull(MusicLogic.pickSession(idle, { it.pkg }, { it.playing }, ya, chosenOnly = true))
        assertEquals("org.telegram.messenger", MusicLogic.pickSession(idle, { it.pkg }, { it.playing }, ya)?.pkg)
        // the selected one paused among other paused ones - the selected one
        assertEquals(ya, MusicLogic.pickSession(idle + S(ya, false), { it.pkg }, { it.playing }, ya, chosenOnly = true)?.pkg)
        // another one even plays (a voice message) - the card still belongs to the selected one
        assertEquals(ya,
            MusicLogic.pickSession(listOf(S("org.telegram.messenger", true), S(ya, false)), { it.pkg }, { it.playing }, ya, chosenOnly = true)?.pkg)
        assertNull(MusicLogic.pickSession(listOf(S("org.telegram.messenger", true)), { it.pkg }, { it.playing }, ya, chosenOnly = true))
        // Xiaomi Music is selected - Yandex does not replace it
        assertEquals("com.miui.player",
            MusicLogic.pickSession(listOf(S(ya, true), S("com.miui.player", false)), { it.pkg }, { it.playing }, "com.miui.player", chosenOnly = true)?.pkg)
        // nothing selected - others are still not taken
        assertNull(MusicLogic.pickSession(idle, { it.pkg }, { it.playing }, null, chosenOnly = true))
        // the "note" (Xiaomi Music) is selected, and Yandex Music from the second slot started playing on the phone - the card is its
        val chip = setOf("com.miui.player", ya)
        assertEquals(ya, MusicLogic.pickSession(listOf(S("com.miui.player", false), S(ya, true)), { it.pkg }, { it.playing },
            "com.miui.player", chosenOnly = true, chip = chip)?.pkg)
        // a playing Telegram not from the chip - no
        assertEquals("com.miui.player", MusicLogic.pickSession(listOf(S("com.miui.player", false), S("org.telegram.messenger", true)),
            { it.pkg }, { it.playing }, "com.miui.player", chosenOnly = true, chip = chip)?.pkg)
    }
}
