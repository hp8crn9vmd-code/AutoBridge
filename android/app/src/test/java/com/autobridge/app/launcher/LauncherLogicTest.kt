package com.autobridge.app.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherLogicTest {
    @Test fun pagerCountsAndClamps() {
        assertEquals(1, Pager.pageCount(0, 8))
        assertEquals(1, Pager.pageCount(8, 8))
        assertEquals(2, Pager.pageCount(9, 8))
        assertEquals(1, Pager.clamp(5, 9, 8))
        assertEquals(0, Pager.clamp(-3, 9, 8))
    }

    @Test fun pagerSlices() {
        val items = (1..9).toList()
        assertEquals((1..8).toList(), Pager.slice(items, 0, 8))
        assertEquals(listOf(9), Pager.slice(items, 1, 8))
        assertEquals(listOf(9), Pager.slice(items, 7, 8))
        assertEquals(emptyList<Int>(), Pager.slice(emptyList<Int>(), 0, 8))
    }

    @Test fun gridPlanFitsAtLeastOneCell() {
        assertEquals(GridPlan.Plan(1, 1), GridPlan.of(10, 10, 100, 100, 10))
        assertEquals(GridPlan.Plan(4, 2), GridPlan.of(1000, 500, 220, 230, 20))
        assertEquals(8, GridPlan.of(1000, 500, 220, 230, 20).perPage)
    }

    @Test fun longPressNeedsSixHundredMsBetweenDownAndUp() {
        assertEquals(Press.TAP, PressLogic.classify(1000, 1599, true))
        assertEquals(Press.LONG, PressLogic.classify(1000, 1600, true))
        assertEquals(Press.TAP, PressLogic.classify(1000, 5000, false))
    }

    @Test fun huExitLongPressNeedsOneSecond() {
        assertEquals(Press.TAP, PressLogic.classify(1000, 1999, true, PressLogic.LONG_HU_EXIT_MS))
        assertEquals(Press.LONG, PressLogic.classify(1000, 2000, true, PressLogic.LONG_HU_EXIT_MS))
    }

    @Test fun debounceDropsSecondTapWithin400ms() {
        val d = Debounce()
        assertTrue(d.allow(10_000))
        assertFalse(d.allow(10_399))
        assertTrue(d.allow(10_400))
        assertFalse(d.allow(10_500))
    }

    @Test fun debounceFirstTapAtZeroIsAllowed() {
        assertTrue(Debounce().allow(0))
    }

    @Test fun launchLockExpiresAfterEightSeconds() {
        val l = LaunchLock()
        assertFalse(l.isLocked(0))
        l.begin("a", 1000)
        assertTrue(l.isLocked(8999))
        assertEquals("a", l.key)
        assertFalse(l.isLocked(9000))
        assertNull(l.key)
        l.begin("b", 0)
        l.finish()
        assertFalse(l.isLocked(1))
    }

    @Test fun appListKeepsOrderWithoutDuplicates() {
        val a = AppRef("a.b", "a.b.Main")
        val b = AppRef("c.d", "c.d.Main")
        var list = AppList.add(AppList.add(emptyList(), a), b)
        list = AppList.add(list, a)
        assertEquals(listOf(a, b), list)
        assertEquals(listOf(b), AppList.remove(list, a))
        assertEquals(listOf(a), AppList.quick(list, 1))
    }

    @Test fun appListHoldsAtMostFourAndMoves() {
        val apps = (1..8).map { AppRef("p$it", "p$it.Main") }
        var list = emptyList<AppRef>()
        for (a in apps) list = AppList.add(list, a)
        assertEquals(apps.take(4), list)
        assertTrue(AppList.full(list))
        assertEquals(apps.take(4), AppList.decode(AppList.encode(apps)))
        assertEquals(listOf(apps[1], apps[0]) + apps.subList(2, 4), AppList.move(list, apps[1], -1))
        assertEquals(list, AppList.move(list, apps[0], -1))
        assertEquals(list, AppList.move(list, apps[7], 1))
    }

    @Test fun allAppsIsWholeCatalogInItsOrder() {
        val c = (1..30).map { AppRef("p$it", "p$it.Main") }
        assertEquals(c, CatalogLists.all(c))
        assertEquals(c.take(2), CatalogLists.all(c.take(2) + c.take(2))) // component duplicates are not shown twice
        assertEquals(emptyList<AppRef>(), CatalogLists.all(emptyList()))
    }

    @Test fun pickerOffersCatalogWithoutFavorites() {
        val c = (1..6).map { AppRef("p$it", "p$it.Main") }
        val favorites = listOf(c[1], c[4], AppRef("gone", "gone.Main"))
        assertEquals(listOf(c[0], c[2], c[3], c[5]), CatalogLists.pickable(c, favorites))
        assertEquals(c, CatalogLists.pickable(c, emptyList()))
        assertEquals(emptyList<AppRef>(), CatalogLists.pickable(c, c))
    }

    @Test fun allAppsPagesCoverCatalogOnce() {
        val c = (1..30).map { AppRef("p$it", "p$it.Main") }
        val perPage = 8
        val pages = Pager.pageCount(c.size, perPage)
        assertEquals(4, pages)
        val seen = (0 until pages).flatMap { Pager.slice(CatalogLists.all(c), it, perPage) }
        assertEquals(c, seen)
        // the remembered page does not run past the end after apps are removed
        assertEquals(1, Pager.clamp(Int.MAX_VALUE / 2, 9, perPage))
    }

    @Test fun appListRoundTripsAndSkipsGarbage() {
        val list = listOf(AppRef("a.b", "a.b.Main"), AppRef("c.d", "c.d.Sub\$Inner"))
        assertEquals(list, AppList.decode(AppList.encode(list)))
        assertEquals(emptyList<AppRef>(), AppList.decode(null))
        assertEquals(listOf(AppRef("x.y", "x.y.Z")), AppList.decode("garbage\n/nope\nx.y/\nx.y/x.y.Z\nx.y/x.y.Z"))
    }

    @Test fun navigatorDefaultsToYandexThenFirstKnown() {
        assertEquals("ru.yandex.yandexnavi",
            NavigatorPick.defaultFor(setOf("com.waze", "ru.yandex.yandexnavi", "other")))
        assertEquals("ru.yandex.yandexmaps",
            NavigatorPick.defaultFor(setOf("com.waze", "ru.yandex.yandexmaps")))
        assertEquals("com.google.android.apps.maps",
            NavigatorPick.defaultFor(setOf("app.organicmaps", "com.google.android.apps.maps")))
        assertNull(NavigatorPick.defaultFor(setOf("other")))
    }

    @Test fun savedNavigatorWinsOnlyWhileInstalled() {
        val installed = setOf("com.waze", "ru.yandex.yandexnavi")
        assertEquals("com.waze", NavigatorPick.effective("com.waze", installed))
        assertEquals("ru.yandex.yandexnavi", NavigatorPick.effective("gone.app", installed))
        assertNull(NavigatorPick.effective("x", emptySet()))
    }

    @Test fun netLabels() {
        assertEquals("5G", NetLabel.cellular(20))
        assertEquals("4G", NetLabel.cellular(13))
        assertEquals("3G", NetLabel.cellular(3))
        assertEquals("2G", NetLabel.cellular(1))
        assertEquals("4G", NetLabel.cellular(null))
    }

    @Test fun cardViewRestoresOldPrefs() {
        assertEquals(CardView.NAVIGATOR, CardView.restore("junk"))
        assertEquals(CardView.CLOCK, CardView.restore("CLOCK"))
        assertEquals(CardView.MUSIC, CardView.restore(null, CardView.MUSIC))
        assertEquals(HomeLayout.QUAD, HomeLayout.restore(null))
        assertEquals(HomeLayout.WIDE_RIGHT, HomeLayout.restore("WIDE_RIGHT"))
    }


    @Test fun smallTileIsCappedOnWideScreens() {
        val wide = LauncherSpecs.forSize(1920, 720)
        assertTrue(wide.tileSmall < wide.narrow)
        assertEquals(Math.round(wide.t * 4.4).toInt(), wide.tileSmall)
        val r720 = LauncherSpecs.forSize(1280, 720)
        assertEquals(r720.narrow, r720.tileSmall)
    }

    @Test fun afterBackClosesWhenTaskIsGoneOrInBackground() {
        assertEquals(TaskCheck.AfterBack.CLOSED, TaskCheck.afterBack(0, last = false))
        assertEquals(TaskCheck.AfterBack.CLOSED, TaskCheck.afterBack(1, last = true))
        // moveTaskToBack: the task remains first but is not visible
        assertEquals(TaskCheck.AfterBack.CLOSED, TaskCheck.afterBack(TaskCheck.MOVED_TO_BACK, last = false))
    }

    @Test fun afterBackKeepsPollingWhileTopOrUnknown() {
        assertEquals(TaskCheck.AfterBack.STAYED_MORE, TaskCheck.afterBack(2, last = false))
        assertEquals(TaskCheck.AfterBack.STAYED, TaskCheck.afterBack(2, last = true))
        assertEquals(TaskCheck.AfterBack.UNKNOWN_MORE, TaskCheck.afterBack(-1, last = false))
        assertEquals(TaskCheck.AfterBack.UNKNOWN, TaskCheck.afterBack(-1, last = true))
    }

    @Test fun backNeverBlocksTouchesForLongAndGivesUpBeforeTwoSeconds() {
        // touches: no longer than a second after Back, even if the state was never learned
        assertTrue(TaskCheck.blockedAfterBack(1_000, 900))
        assertTrue(TaskCheck.blockedAfterBack(1_899, 900))
        assertFalse(TaskCheck.blockedAfterBack(1_900, 900))
        assertFalse(TaskCheck.blockedAfterBack(5_000, 900))
        assertFalse(TaskCheck.blockedAfterBack(1_000, 0)) // there was no Back / the check is over
        assertTrue(TaskCheck.BACK_BLOCK_MS <= 1_000)
        // the decision with an unknown state is at the last check, no later than 1.5 s after Back
        assertEquals(1_500L, TaskCheck.BACK_CHECKS.sum())
        assertTrue(TaskCheck.BACK_CHECKS.sum() > TaskCheck.BACK_BLOCK_MS)
        // -1 on all checks ends in UNKNOWN: EmbedHost considers the app gone and returns to the home screen
        var result = TaskCheck.afterBack(-1, last = false)
        for (i in 1 until TaskCheck.BACK_CHECKS.size) {
            assertEquals(TaskCheck.AfterBack.UNKNOWN_MORE, result)
            result = TaskCheck.afterBack(-1, last = i == TaskCheck.BACK_CHECKS.size - 1)
        }
        assertEquals(TaskCheck.AfterBack.UNKNOWN, result)
    }

    @Test fun backGoesToPreviousLauncherScreenOrHome() {
        val screens = listOf(Area.AllApps, Area.Picker, Area.Settings, Area.Calls, Area.Players)
        for (a in screens) {
            assertTrue(BackNav.enabled(a))
            assertEquals(Area.Home, BackNav.target(a, null))
            assertEquals(Area.Home, BackNav.target(a, Area.Home))
            assertEquals(a, BackNav.remembered(a))
        }
        // from the app picker opened from settings - back to settings
        assertEquals(Area.Settings, BackNav.target(Area.Picker, Area.Settings))
        // we do not remember ourselves or embedded windows: go to the home screen
        assertEquals(Area.Home, BackNav.target(Area.Settings, Area.Settings))
        assertEquals(Area.Home, BackNav.target(Area.AllApps, Area.Navigator))
        assertNull(BackNav.remembered(Area.Home))
        assertNull(BackNav.remembered(Area.Navigator))
        assertNull(BackNav.remembered(Area.App(AppRef("a.b", "c"))))
    }

    @Test fun backInsideAboutStepsLicenseThenSystemThenLeaves() {
        // the license text is open -> the license list -> "System" -> no more steps inside settings
        assertEquals(SettingsPage.ABOUT to false, BackNav.settingsStep(SettingsPage.ABOUT, licenseOpen = true))
        assertEquals(SettingsPage.SYSTEM to false, BackNav.settingsStep(SettingsPage.ABOUT, licenseOpen = false))
        for (p in SettingsPage.entries.filter { it != SettingsPage.ABOUT && it != SettingsPage.COLORS }) {
            assertNull(BackNav.settingsStep(p, licenseOpen = false))
        }
    }

    @Test fun backFromColorsReturnsToLook() {
        assertEquals(SettingsPage.LOOK to false, BackNav.settingsStep(SettingsPage.COLORS, licenseOpen = false))
    }

    @Test fun railBackIsGreyOnlyOnHome() {
        assertFalse(BackNav.enabled(Area.Home))
        assertTrue(BackNav.enabled(Area.Navigator))
        assertTrue(BackNav.enabled(Area.App(AppRef("a.b", "c"))))
    }

    @Test fun relaunchOnShowOnlyWhenTaskMissingOrStale() {
        assertTrue(TaskCheck.needsRelaunch(0, stale = false))
        assertTrue(TaskCheck.needsRelaunch(1, stale = false))
        assertFalse(TaskCheck.needsRelaunch(2, stale = true))
        assertTrue(TaskCheck.needsRelaunch(TaskCheck.MOVED_TO_BACK, stale = false))
        // -1 without Back with an unknown result does not flash "Launching…" on every show
        assertFalse(TaskCheck.needsRelaunch(-1, stale = false))
        assertTrue(TaskCheck.needsRelaunch(-1, stale = true))
    }

    @Test fun handOffCountsOnlyForANewForeignPackage() {
        // Gemini -> the Google app's assistant (ADR 0137)
        assertTrue(TaskCheck.handedOff("com.google.android.googlequicksearchbox", "com.google.android.apps.bard", "com.google.android.youtube"))
        assertTrue(TaskCheck.handedOff("com.google.android.googlequicksearchbox", "com.google.android.apps.bard", null))
        // the slot's previous app left behind is not a hand-off, nor is an unknown top
        assertFalse(TaskCheck.handedOff("com.google.android.youtube", "com.google.android.apps.bard", "com.google.android.youtube"))
        assertFalse(TaskCheck.handedOff(null, "com.google.android.apps.bard", null))
        assertFalse(TaskCheck.handedOff("com.google.android.apps.bard", "com.google.android.apps.bard", null))
    }

    @Test fun quickRelaunchOfTheSameAppContinuesItsOpen() {
        assertTrue(TaskCheck.continuesOpen(sameKey = true, doneAt = 1000, now = 1100))
        assertFalse(TaskCheck.continuesOpen(sameKey = true, doneAt = 1000, now = 1000 + TaskCheck.REOPEN_MS))
        assertFalse(TaskCheck.continuesOpen(sameKey = false, doneAt = 1000, now = 1100))
        assertFalse(TaskCheck.continuesOpen(sameKey = true, doneAt = 0, now = 100)) // no open finished yet
    }

    @Test fun refreshRightAfterOwnLaunchDoesNotRelaunchAComingUpTask() {
        // the tap's refresh 65 ms after launch sees the warm task still behind the old one (6.4.9 report)
        assertTrue(TaskCheck.settling(noBack = true, launchedAt = 1000, now = 1065, state = TaskCheck.BACKGROUND))
        assertTrue(TaskCheck.settling(noBack = true, launchedAt = 1000, now = 1100, state = TaskCheck.MOVED_TO_BACK))
        // no task / unknown, after Back, or after the settle time: relaunch as before
        assertFalse(TaskCheck.settling(noBack = true, launchedAt = 1000, now = 1065, state = TaskCheck.NONE))
        assertFalse(TaskCheck.settling(noBack = true, launchedAt = 1000, now = 1065, state = TaskCheck.UNKNOWN))
        assertFalse(TaskCheck.settling(noBack = false, launchedAt = 1000, now = 1065, state = TaskCheck.BACKGROUND))
        assertFalse(TaskCheck.settling(noBack = true, launchedAt = 1000, now = 1000 + TaskCheck.SETTLE_MS, state = TaskCheck.BACKGROUND))
        assertFalse(TaskCheck.settling(noBack = true, launchedAt = 0, now = 100, state = TaskCheck.BACKGROUND))
    }

    @Test fun vanishedNeedsTopSeenBefore() {
        assertFalse(TaskCheck.vanished(0, seenTop = false)) // the app is still starting
        assertTrue(TaskCheck.vanished(0, seenTop = true))
        assertFalse(TaskCheck.vanished(1, seenTop = true)) // a dialog of another package in the same task is not a close
        assertFalse(TaskCheck.vanished(TaskCheck.MOVED_TO_BACK, seenTop = true))
        assertFalse(TaskCheck.vanished(-1, seenTop = true))
    }

    @Test fun playerChipHasPhoneAndLastOnlinePlayer() {
        val none = PlayerChip.slots(emptySet(), null, null)
        assertEquals(listOf(PlayerChip.Slot(PlayerChip.Kind.PHONE, null, true)), none)
        // nothing was listened to: the first installed online player
        val all = setOf(PlayerChip.YANDEX, PlayerChip.YT_MUSIC, PlayerChip.VK, "x")
        assertEquals(listOf(PlayerChip.Kind.PHONE, PlayerChip.Kind.YANDEX), PlayerChip.slots(all, null, null).map { it.kind })
        // the second slot is replaced by what was listened to last
        val vk = PlayerChip.slots(all, PlayerChip.VK, PlayerChip.VK)
        assertEquals(listOf(PlayerChip.Kind.PHONE, PlayerChip.Kind.VK), vk.map { it.kind })
        assertEquals(listOf(false, true), vk.map { it.selected })
        // the last one was removed - the first installed one again
        assertEquals(PlayerChip.YT_MUSIC, PlayerChip.slots(setOf(PlayerChip.YT_MUSIC), null, PlayerChip.VK)[1].pkg)
        // another player was chosen (not from the chip): no button is highlighted
        assertEquals(listOf(false, false), PlayerChip.slots(setOf(PlayerChip.YANDEX), "com.spotify", null).map { it.selected })
    }

    @Test fun playerChipSlotsFromSettings() {
        val all = setOf(PlayerChip.YANDEX, PlayerChip.YT_MUSIC, PlayerChip.VK, "com.aimp")
        // a pinned second slot takes precedence over the last one heard
        assertEquals(PlayerChip.YT_MUSIC, PlayerChip.slots(all, null, PlayerChip.VK, fixedOnline = PlayerChip.YT_MUSIC)[1].pkg)
        // the pinned one was removed - the last one again
        assertEquals(PlayerChip.VK, PlayerChip.onlineSlot(all - PlayerChip.YT_MUSIC, PlayerChip.VK, PlayerChip.YT_MUSIC))
        // the first slot is our own player from settings, selected both when it plays and when no player is set
        val local = PlayerChip.slots(all, "com.aimp", null, local = "com.aimp")
        assertEquals("com.aimp", local[0].pkg)
        assertTrue(local[0].selected)
        // any player can be pinned to the second slot, not only an online service
        val aimp2 = PlayerChip.slots(all, null, PlayerChip.VK, fixedOnline = "com.aimp")[1]
        assertEquals(PlayerChip.Slot(PlayerChip.Kind.APP, "com.aimp", false), aimp2)
        // an online service in the first; the second then does not duplicate it
        val ya = PlayerChip.slots(all, null, PlayerChip.YANDEX, local = PlayerChip.YANDEX)
        assertEquals(listOf(PlayerChip.YANDEX, PlayerChip.YT_MUSIC), ya.map { it.pkg })
        assertEquals(PlayerChip.YT_MUSIC, PlayerChip.slots(all, null, null, local = PlayerChip.YANDEX, fixedOnline = PlayerChip.YANDEX)[1].pkg)
        // settings lists: found players plus installed online ones; in the second online ones first
        val players = PlayerChip.allPlayers(listOf("com.aimp", PlayerChip.VK), setOf(PlayerChip.YANDEX, PlayerChip.VK))
        assertEquals(listOf("com.aimp", PlayerChip.VK, PlayerChip.YANDEX), players)
        assertEquals(listOf(PlayerChip.YANDEX, PlayerChip.VK, "com.aimp"), PlayerChip.secondSlotPlayers(players))
    }

    @Test fun lastOnlineChangesOnlyOnOnlinePlayers() {
        assertEquals(PlayerChip.VK, PlayerChip.lastOnline(PlayerChip.YANDEX, PlayerChip.VK))
        assertEquals(PlayerChip.YANDEX, PlayerChip.lastOnline(PlayerChip.YANDEX, "com.spotify"))
        assertEquals(PlayerChip.YANDEX, PlayerChip.lastOnline(PlayerChip.YANDEX, null))
        assertEquals(null, PlayerChip.lastOnline(null, null))
    }

    @Test fun lastLocalKeptWhileOnlinePlays() {
        assertEquals("com.aimp", PlayerChip.lastLocal("com.aimp", PlayerChip.YANDEX))
        assertEquals("com.spotify", PlayerChip.lastLocal("com.aimp", "com.spotify"))
        assertEquals("com.aimp", PlayerChip.lastLocal("com.aimp", null))
        assertEquals(null, PlayerChip.lastLocal(null, PlayerChip.VK))
    }

    @Test fun settingsGridBordersMatchOnAllResolutions() {
        for (row in LauncherSpecs.TABLE) {
            val s = LauncherSpecs.forSize(row[0], row[1])
            val h = row[1] - s.g8 - s.statusH - s.g8 - s.m // grid height under the status bar
            val gap = s.g8
            assertEquals(0, SettingsGrid.top(0, h, gap))
            assertEquals(h, SettingsGrid.bottom(SettingsGrid.ROWS - 1, h, gap))
            for (i in 0 until SettingsGrid.ROWS - 1) {
                // exactly the gap between rows, rows of the same height +-1 px
                assertEquals(gap, SettingsGrid.top(i + 1, h, gap) - SettingsGrid.bottom(i, h, gap))
                val a = SettingsGrid.bottom(i, h, gap) - SettingsGrid.top(i, h, gap)
                val b = SettingsGrid.bottom(i + 1, h, gap) - SettingsGrid.top(i + 1, h, gap)
                assertTrue("${row[0]}x${row[1]}", kotlin.math.abs(a - b) <= 1)
            }
        }
    }

    @Test fun settingsGridPortraitHasSevenRowsOnTheSameBorders() {
        for (row in LauncherSpecs.PORTRAIT_TABLE) {
            val s = LauncherSpecs.forSize(row[0], row[1])
            val h = row[1] - s.bottomRailH - s.g8 - s.statusH - s.g8 - s.t - s.g8 - s.padBottom
            val gap = s.g8
            val rows = SettingsGrid.PORTRAIT_ROWS
            assertEquals(0, SettingsGrid.top(0, h, gap, rows))
            assertEquals(h, SettingsGrid.bottom(rows - 1, h, gap, rows))
            for (i in 0 until rows - 1) {
                assertEquals(gap, SettingsGrid.top(i + 1, h, gap, rows) - SettingsGrid.bottom(i, h, gap, rows))
            }
            // a row no lower than the touch target: T pills fit when there is room for margins
            assertTrue("${row[0]}x${row[1]}", SettingsGrid.bottom(0, h, gap, rows) - SettingsGrid.top(0, h, gap, rows) >= s.t)
        }
    }

    @Test fun themeChoiceRestoresOldNamesAsDarkAndAutoFollowsHeadlights() {
        assertEquals(ThemeChoice.DARK, ThemeChoice.restore("GOLD_LIGHT"))
        assertEquals(ThemeChoice.DARK, ThemeChoice.restore("GOLD"))
        assertEquals(ThemeChoice.LIGHT, ThemeChoice.restore("LIGHT"))
        assertFalse(ThemeChoice.light(ThemeChoice.AUTO, null)) // the HU has not sent anything yet
        assertTrue(ThemeChoice.light(ThemeChoice.AUTO, 0)) // day
        assertFalse(ThemeChoice.light(ThemeChoice.AUTO, 1)) // night
        assertFalse(ThemeChoice.light(ThemeChoice.AUTO, 2))
        assertTrue(ThemeChoice.light(ThemeChoice.LIGHT, 1))
    }

    @Test fun fullscreenRailHidesAfterTwoReadsAndShowsOnDoubt() {
        val t = FullscreenApp.Tracker()
        assertFalse(t.update(1, 10_000))
        assertTrue(t.update(1, 10_500))
        // a window size change because of the hidden rail: a short "no" does not bring the rail back
        t.resized(10_600)
        assertTrue(t.update(0, 11_000))
        assertTrue(t.update(-1, 11_500))
        assertTrue(t.update(1, 12_000))
        // exiting with the YouTube button after settling - the rail is visible right away; unknown - also visible
        assertFalse(t.update(0, 12_500))
        assertTrue(FullscreenApp.watched(FullscreenApp.YOUTUBE))
        assertFalse(FullscreenApp.watched(PlayerChip.YT_MUSIC))
        val u = FullscreenApp.Tracker()
        u.update(1, 0); u.update(1, 500)
        assertFalse(u.update(-1, 5_000))
    }

    @Test fun hintsDefaultOffForAll() {
        for (pkg in NavigatorPick.KNOWN) assertFalse(pkg, NavigatorPick.hintsDefault(pkg))
    }

    @Test fun wazeWithoutHintsAndShadowAa() {
        assertTrue(NavigatorPick.noHints(NavigatorPick.WAZE))
        assertFalse(NavigatorPick.noHints(NavigatorPick.GOOGLE_MAPS))
        assertFalse(NavigatorPick.shadowWanted(true, NavigatorPick.WAZE) { true })
        assertTrue(NavigatorPick.shadowWanted(true, NavigatorPick.GOOGLE_MAPS) { true })
    }

    @Test fun arabicNavigatorsGoogleAndWaze() {
        val all = setOf(NavigatorPick.YANDEX_NAVI, NavigatorPick.DGIS, NavigatorPick.GOOGLE_MAPS, NavigatorPick.WAZE)
        assertEquals(NavigatorPick.GOOGLE_MAPS, NavigatorPick.defaultFor(all, arabic = true))
        assertEquals(NavigatorPick.YANDEX_NAVI, NavigatorPick.defaultFor(all))
        assertEquals(NavigatorPick.WAZE, NavigatorPick.defaultFor(setOf(NavigatorPick.DGIS, NavigatorPick.WAZE), arabic = true))
        assertNull(NavigatorPick.defaultFor(setOf(NavigatorPick.DGIS), arabic = true))
        // a saved 2GIS has no effect in Arabic, Waze does
        assertEquals(NavigatorPick.GOOGLE_MAPS, NavigatorPick.effective(NavigatorPick.DGIS, all, arabic = true))
        assertEquals(NavigatorPick.WAZE, NavigatorPick.effective(NavigatorPick.WAZE, all, arabic = true))
        assertEquals(NavigatorPick.DGIS, NavigatorPick.effective(NavigatorPick.DGIS, all))
    }

    @Test fun chineseNavigatorsAreOnlyAmap() {
        assertEquals(listOf(NavigatorPick.AMAP, NavigatorPick.AMAP_AUTO), NavigatorPick.tiles(true, chinese = true))
        // neither Google nor Waze: not in tiles, not as default, not saved
        val all = setOf(NavigatorPick.GOOGLE_MAPS, NavigatorPick.WAZE, NavigatorPick.AMAP, NavigatorPick.AMAP_AUTO)
        assertEquals(NavigatorPick.AMAP, NavigatorPick.defaultFor(all, arabic = true, chinese = true))
        assertNull(NavigatorPick.defaultFor(setOf(NavigatorPick.GOOGLE_MAPS, NavigatorPick.WAZE), arabic = true, chinese = true))
        assertEquals(NavigatorPick.AMAP, NavigatorPick.effective(NavigatorPick.GOOGLE_MAPS, all, arabic = true, chinese = true))
        // two versions are independent: the saved one holds, a removed one yields to the other
        assertEquals(NavigatorPick.AMAP_AUTO, NavigatorPick.effective(NavigatorPick.AMAP_AUTO, all, arabic = true, chinese = true))
        assertEquals(NavigatorPick.AMAP_AUTO, NavigatorPick.effective(NavigatorPick.AMAP, setOf(NavigatorPick.AMAP_AUTO), arabic = true, chinese = true))
    }

    @Test fun amapOnlyInChineseBranch() {
        for (arabic in listOf(false, true)) {
            assertFalse(NavigatorPick.AMAP in NavigatorPick.tiles(arabic) || NavigatorPick.AMAP_AUTO in NavigatorPick.tiles(arabic))
            assertFalse(NavigatorPick.AMAP in NavigatorPick.known(arabic) || NavigatorPick.AMAP_AUTO in NavigatorPick.known(arabic))
        }
        assertEquals(listOf(NavigatorPick.GOOGLE_MAPS, NavigatorPick.WAZE), NavigatorPick.tiles(true))
    }

    @Test fun amapIsWindowOnlyAndNeverWakesShadowAa() {
        assertTrue(NavigatorPick.noHints(NavigatorPick.AMAP))
        assertTrue(NavigatorPick.noHints(NavigatorPick.AMAP_AUTO))
        val nav = NavigatorPick.effective(NavigatorPick.AMAP, setOf(NavigatorPick.GOOGLE_MAPS, NavigatorPick.AMAP), arabic = true, chinese = true)
        assertEquals(NavigatorPick.AMAP, nav)
        assertFalse(NavigatorPick.shadowWanted(true, nav) { true })
    }

    @Test fun navigatorTilesFitTwoRowsAndAreKnown() {
        // tiles two per row, two rows for them in settings (five rows: tiles, prompts, scale, restart)
        for ((arabic, chinese) in listOf(false to false, true to false, true to true)) {
            val tiles = NavigatorPick.tiles(arabic, chinese)
            assertTrue(tiles.size <= 4)
            assertEquals(tiles.size, tiles.distinct().size)
            for (pkg in tiles) assertEquals(pkg, NavigatorPick.effective(pkg, setOf(pkg), arabic, chinese))
        }
    }

    @Test fun arabicHidesYandexMusic() {
        val ar = PlayerChip.online(true)
        val inst = setOf(PlayerChip.YANDEX, PlayerChip.VK)
        assertEquals(PlayerChip.VK, PlayerChip.onlineSlot(inst, PlayerChip.YANDEX, null, online = ar))
        assertEquals(PlayerChip.VK, PlayerChip.onlineSlot(inst, null, PlayerChip.YANDEX, online = ar))
        assertEquals(PlayerChip.YANDEX, PlayerChip.onlineSlot(inst, null, null))
        assertEquals(listOf("x", PlayerChip.VK), PlayerChip.allPlayers(listOf("x", PlayerChip.YANDEX), inst, ar))
        val slots = PlayerChip.slots(inst, PlayerChip.YANDEX, null, local = PlayerChip.YANDEX, online = ar)
        assertNull(slots[0].pkg)
        assertTrue(slots[0].selected)
        assertEquals(PlayerChip.VK, slots[1].pkg)
    }

    @Test fun shadowAaFollowsNavigatorHints() {
        val hints = mapOf("com.google.android.apps.maps" to false, "ru.dublgis.dgismobile" to true)
        val of = { p: String -> hints[p] ?: true }
        assertFalse(NavigatorPick.shadowWanted(true, "com.google.android.apps.maps", of))
        assertTrue(NavigatorPick.shadowWanted(true, "com.google.android.apps.maps") { true })
        assertFalse(NavigatorPick.shadowWanted(false, "com.google.android.apps.maps") { true })
    }

    @Test fun shadowAaOnlyForGoogleMaps() {   // h1041: Yandex and 2GIS send prompts through our own Car App host
        for (pkg in listOf(NavigatorPick.YANDEX_NAVI, NavigatorPick.YANDEX_MAPS, NavigatorPick.DGIS, NavigatorPick.WAZE, null))
            assertFalse(pkg.toString(), NavigatorPick.shadowWanted(true, pkg) { true })
    }

    @Test fun needsPlusOnlyYandex() {
        assertTrue(NavigatorPick.needsPlus("ru.yandex.yandexnavi"))
        assertTrue(NavigatorPick.needsPlus("ru.yandex.yandexmaps"))
        assertFalse(NavigatorPick.needsPlus("ru.dublgis.dgismobile"))
        assertFalse(NavigatorPick.needsPlus(null))
    }

    @Test fun doubleBackWithinWindow() {
        assertFalse(DoubleBack.isDouble(0L, 1000L))
        assertTrue(DoubleBack.isDouble(1000L, 2000L))
        assertTrue(DoubleBack.isDouble(1000L, 1000L + DoubleBack.WINDOW_MS))
        assertFalse(DoubleBack.isDouble(1000L, 1001L + DoubleBack.WINDOW_MS))
    }

    @Test fun sidebarHoldsTheFirstSixAppsAndKnowsTheOpenOne() {
        val apps = (1..8).map { AppRef("p$it", "p$it.Main") }
        assertEquals(apps.take(AppList.MAX), sidebarApps(apps))
        assertTrue(isOpen(apps[0], Area.App(apps[0]), null))
        assertFalse(isOpen(apps[1], Area.App(apps[0]), null))
        assertTrue(isOpen(apps[2], Area.Navigator, "p3"))
        assertFalse(isOpen(apps[2], Area.Home, "p3"))
    }
}
