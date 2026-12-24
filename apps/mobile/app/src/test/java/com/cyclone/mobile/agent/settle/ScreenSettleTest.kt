package com.cyclone.mobile.agent.settle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenSettleTest {
    /** A scripted screen: each capture returns the next frame; null throws like OBSERVATION_CHANGED_DURING_CAPTURE. */
    private class Script(vararg frames: Frame?) {
        private val queue = frames.toMutableList()
        var now = 0L
        var captures = 0
        fun capture(): Frame {
            captures++
            val frame = if (queue.size > 1) queue.removeAt(0) else queue.firstOrNull()
            return frame ?: throw IllegalStateException("OBSERVATION_CHANGED_DURING_CAPTURE")
        }
    }

    private data class Frame(val pkg: String, val fp: String, val actionable: Int = 5, val loading: Boolean = false, val bars: String = "")

    private fun sample(frame: Frame) = SettleSample(frame.pkg, frame.fp, frame.actionable, frame.loading, frame.bars)

    private fun run(script: Script, before: String = "home", budget: SettleBudget = SettleBudget(),
                    requireStable: Boolean = true, target: (Frame) -> Boolean) =
        SettleController.run(before, budget, script::capture, ::sample, target, requireStable,
            nowMs = { script.now }, sleepMs = { script.now += it })

    private val clock = "com.google.android.deskclock"

    @Test fun alpha22ClockLaunchIsVerifiedInsteadOfLost() {
        // alpha.22: the first capture during the launch animation threw and the after-state was reported missing.
        val script = Script(null, null, Frame(clock, "splash", actionable = 0, loading = true),
            Frame(clock, "alarms"), Frame(clock, "alarms"))
        val outcome = run(script) { it.pkg == clock }
        assertEquals(SettleState.READY, outcome.state)
        assertEquals(2, outcome.captureErrors)
        assertEquals("alarms", outcome.value!!.fp)
        assertTrue("well inside the fast window", outcome.waitedMs < 1_800)
    }

    @Test fun aSlowSplashExtendsTheWaitOnlyWhileItIsLoading() {
        val frames = arrayOfNulls<Frame>(20).mapIndexed { i, _ -> Frame(clock, "splash", actionable = 0, loading = true) } +
            listOf(Frame(clock, "home"), Frame(clock, "home"))
        val outcome = run(Script(*frames.toTypedArray())) { it.pkg == clock }
        assertEquals(SettleState.READY, outcome.state)
        assertTrue(outcome.extended)
        assertTrue(outcome.waitedMs > 1_800)
    }

    @Test fun aSpinnerThatNeverEndsStopsAtTheCeiling() {
        val outcome = run(Script(Frame(clock, "spin", loading = true))) { it.pkg == clock }
        assertEquals(SettleState.LOADING, outcome.state)
        val budget = SettleBudget()
        assertTrue(outcome.waitedMs in (budget.fastMs + budget.extendedMs)..(budget.fastMs + budget.extendedMs + 500))
    }

    @Test fun aBarThatStandsStillIsPartOfThePage() {
        // Settings, Storage: its bars show what is in use. Every tap that ended there took the whole 9.8 s.
        val script = Script(Frame(clock, "storage", bars = "a=40/100 b=7/100"))
        val outcome = run(script, requireStable = false) { it.fp == "storage" }
        assertEquals(SettleState.READY, outcome.state)
        assertTrue("${outcome.waitedMs}", outcome.waitedMs in SettleController.STILL_MS..900)
    }

    @Test fun aBarIsRecognisedUnderBothItsNames() {
        val nodes = org.json.JSONArray().put(org.json.JSONObject().put("id", "n1").put("role", "progress").put("range", "100.0/100.0"))
            .put(org.json.JSONObject().put("id", "n2").put("role", "progress"))
        val bars = com.cyclone.mobile.gateway.GatewayV33ActionAdapter.bars(nodes)
        fun bar(name: String, id: String) = com.cyclone.mobile.gateway.GatewayV33ActionAdapter.isBar(org.json.JSONObject().put(name, id), bars)
        assertEquals(mapOf("n1" to "100.0/100.0"), bars)
        assertTrue(bar("rawNodeId", "n1") && bar("id", "n1"))
        assertFalse("a spinner has no value", bar("rawNodeId", "n2") || bar("id", "n2"))
    }

    @Test fun aBarThatMovesIsStillLoading() {
        val frames = (0..9).map { Frame(clock, "page", bars = "a=${it * 10}/100") } + Frame(clock, "page")
        val outcome = run(Script(*frames.toTypedArray()), requireStable = false) { it.fp == "page" }
        assertEquals(SettleState.READY, outcome.state)
        assertEquals("only when the bar was gone", 11, outcome.captures)
    }

    @Test fun aPcGetsItsAnswerBeforeItStopsWaiting() {
        val busy = Script(Frame(clock, "splash", loading = true))
        val outcome = run(busy, budget = SettleBudgets.budgetFor("nobody", SettleBudget()).within(5_000)) { true }
        assertEquals(SettleState.LOADING, outcome.state)
        assertTrue("${outcome.waitedMs}", outcome.waitedMs in 5_000..5_300)
        assertEquals(300L, SettleBudget().within(-40).let { it.fastMs + it.extendedMs })
        assertEquals(SettleBudget(), SettleBudget().within(null))
    }

    @Test fun aDeadScreenStopsEarlyAndIsReportedUnchanged() {
        val outcome = run(Script(Frame("launcher", "home")), before = "home") { false }
        assertEquals(SettleState.UNCHANGED, outcome.state)
        assertFalse(outcome.extended)
        assertTrue(outcome.waitedMs <= 1_800 + 150)
    }

    @Test fun aTapIsJudgedOnItsFirstChangedFrame() {
        val script = Script(Frame("app", "next"))
        val outcome = run(script, before = "page", requireStable = false) { it.fp != "page" }
        assertEquals(SettleState.READY, outcome.state)
        assertEquals(1, script.captures)
        assertEquals(0L, outcome.waitedMs)
    }

    @Test fun aLoadingSignOnADeadPageDoesNotHoldTheTaskUp() {
        fun wait(quiet: Boolean, vararg frames: Frame): SettleOutcome<Frame> {
            var now = 0L
            val script = Script(*frames)
            return SettleController.run("home", SettleBudget(), script::capture, { sample(it).copy(detail = it.fp) }, { it.fp != "home" }, requireStable = false,
                nowMs = { now }, sleepMs = { now += it }, beforeDetail = "home", quietForMs = { if (quiet) now else 100L })
        }
        val dead = wait(true, Frame("web", "page", loading = true))
        assertTrue("${dead.waitedMs}", dead.waitedMs in 3_000..3_400)
        assertEquals("it still says that it may not be all there", SettleState.LOADING, dead.state)
        assertTrue("something still happens on it: wait on", wait(false, Frame("web", "page", loading = true)).waitedMs > 9_000)
        assertTrue("ready as soon as the sign is gone", wait(true, Frame("web", "page", loading = true), Frame("web", "done")).waitedMs < 700)
    }

    @Test fun onlyWhatAPersonCanSeeIsALoadingSign() {
        fun seen(json: String) = com.cyclone.mobile.gateway.GatewayV33ActionAdapter.seen(org.json.JSONObject(json))
        assertTrue(seen("""{"bounds":{"left":0,"top":10,"right":900,"bottom":18}}"""))
        assertFalse("scrolled away", seen("""{"bounds":{"left":50,"top":2325,"right":1031,"bottom":2325}}"""))
        assertFalse(seen("""{"visibleToUser":false,"bounds":{"left":0,"top":10,"right":900,"bottom":90}}"""))
        assertTrue("no place known: believe it", seen("{}"))
    }

    @Test fun betweenTwoKeysOneGlanceIsEnough() {
        fun glance(vararg frames: Frame?, detail: String): SettleOutcome<Frame> {
            var now = 0L
            val script = Script(*frames)
            return SettleController.run("page", SettleBudget(), script::capture, { sample(it).copy(detail = it.fp) }, { false }, requireStable = false,
                nowMs = { now }, sleepMs = { now += it }, beforeDetail = detail, quietForMs = { 0L }, glance = true)
        }
        assertEquals("the key showed at once", 0L, glance(Frame("pad", "5"), detail = "0").waitedMs)
        assertTrue("a key that shows nothing holds nobody up", glance(Frame("pad", "0"), detail = "0").waitedMs in 200..400)
        assertEquals("no look at all is no answer: keep trying", "pad", glance(null, null, Frame("pad", "5"), detail = "0").value?.pkg)
    }

    @Test fun capturesThatKeepFailingEndWithoutAValueAtTheCeiling() {
        val outcome = run(Script(null)) { true }
        assertEquals(SettleState.MOVING, outcome.state)
        assertEquals(null, outcome.value)
        assertEquals(outcome.captures, outcome.captureErrors)
    }

    @Test fun cancellationWins() {
        val script = Script(null)
        val outcome = SettleController.run("home", SettleBudget(), script::capture, ::sample, { true },
            nowMs = { script.now }, sleepMs = { script.now += it }, cancelled = { true })
        assertEquals("cancelled", outcome.reason)
        assertEquals(1, script.captures)
    }

    @Test fun loadingEvidenceComesFromRolesIdsAndShortStatusText() {
        fun ev(vararg e: Triple<String, String, String>, actionable: Int = 3, launch: Boolean = false) =
            ScreenStateClassifier.loadingEvidence("com.example", e.toList(), actionable, launch)
        assertTrue(ev(Triple("progress", "", "")))
        assertTrue(ev(Triple("generic", "com.example:id/loading_spinner", "")))
        assertTrue(ev(Triple("text", "", "Loading…")))
        assertTrue(ev(Triple("text", "", "Even geduld")))
        assertFalse(ev(Triple("text", "", "Loading screens explained: a long article title about apps")))
        assertFalse(ev(Triple("button", "", "Alarms")))
        listOf("Opening", "Connecting flights", "Preparing the dough", "Laden und Preise").forEach { assertFalse(it, ev(Triple("text", "", it))) }
        listOf("Opening…", "Connecting...", "Signing in to your account…", "Loading", "Please wait").forEach { assertTrue(it, ev(Triple("text", "", it))) }
        assertTrue("splash on launch", ev(actionable = 0, launch = true))
        assertFalse("empty page after a tap is a real page", ev(actionable = 0, launch = false))
        assertFalse(ScreenStateClassifier.loadingEvidence("com.cyclone.mobile", emptyList(), 0, true))
    }

    @Test fun waitTelemetryHasNoScreenContent() {
        val outcome = run(Script(null, Frame(clock, "a"), Frame(clock, "a"))) { true }
        val json = outcome.toJson().toString()
        assertFalse(json.contains(clock))
        assertTrue(json.contains("\"state\":\"ready\""))
    }
}

class SettleBudgetsTest {
    @Test fun learnedBudgetsGrowWithSlowAppsAndAreCapped() {
        SettleBudgets.reset()
        val base = SettleBudget()
        assertEquals("no evidence yet: default window", base, SettleBudgets.budgetFor("com.slow", base))
        repeat(5) { SettleBudgets.record("com.slow", 9_000) }
        val learned = SettleBudgets.budgetFor("com.slow", base)
        assertEquals(13_500L, learned.fastMs + learned.extendedMs)
        repeat(20) { SettleBudgets.record("com.slower", 30_000) }
        val capped = SettleBudgets.budgetFor("com.slower", base)
        assertEquals(15_000L, capped.fastMs + capped.extendedMs)
        repeat(5) { SettleBudgets.record("com.fast", 400) }
        assertEquals("a fast app never shrinks the default window", base, SettleBudgets.budgetFor("com.fast", base))
        SettleBudgets.forget("com.slow")
        assertEquals(base, SettleBudgets.budgetFor("com.slow", base))
    }

    // ---- driver 9.2 ---------------------------------------------------------------------------------------------------

    private data class Page(val fp: String, val detail: String, val loading: Boolean = false)

    /** A page over time: [at] says what is on screen, [quiet] how long ago it last changed. */
    private fun watch(quiet: (Long) -> Long, at: (Long) -> Page): SettleOutcome<Page> {
        var now = 0L
        return SettleController.run("home", SettleBudget(), { now += 40; at(now) }, { SettleSample("app", it.fp, 5, it.loading, "", detail = it.detail) },
            { false }, requireStable = false, nowMs = { now }, sleepMs = { now += it }, beforeDetail = "home-1", quietForMs = { quiet(now) })
    }

    @Test fun aPageThatChangedAndStandsStillIsNotWaitedForAnyLonger() {
        val outcome = watch({ it - 200 }) { if (it < 200) Page("home", "home-1") else Page("next", "next-1") }
        assertEquals("next", outcome.value!!.fp)
        assertTrue("${outcome.waitedMs}", outcome.waitedMs in SettleController.FIRST_MS..750)
    }

    @Test fun afterBackAPageThatOnlyFilledItselfIsNotWhereBackLed() {
        var now = 0L
        fun back(at: (Long) -> Page) = SettleController.run("list", SettleBudget(), { now += 40; at(now) },
            { SettleSample("app", it.fp, 5, it.loading, "", detail = it.detail) }, { it.detail != "list-1" }, requireStable = false,
            nowMs = { now }, sleepMs = { now += it }, beforeDetail = "list-1", quietForMs = { 400 }, notLeftYet = { it.fp == "list" })
        val left = back { if (it < 600) Page("list", "list-2") else Page("home", "home-1") }
        assertEquals("home", left.value!!.fp)
        assertTrue("${left.waitedMs}", left.waitedMs < SettleController.RESTLESS_MS)
        // Back that stays on the page (it closed something in it) is still an answer, after at most a second.
        now = 0L
        val stayed = back { Page("list", "list-2") }
        assertEquals("list", stayed.value!!.fp)
        assertTrue("${stayed.waitedMs}", stayed.waitedMs in SettleController.RESTLESS_MS..1_250)

        val adapter = com.cyclone.mobile.gateway.GatewayV33ActionAdapter
        val page = (1..10).map { "button|Row $it" }
        assertTrue(adapter.nearlyTheSame(page, page + "text|Late"))
        assertFalse(adapter.nearlyTheSame(page, page.take(3) + "text|Another page"))
        assertFalse("nothing read yet", adapter.nearlyTheSame(page, emptyList()))
    }

    @Test fun aPageThatNeverStandsStillGetsOneSecond() {
        val outcome = watch({ 0 }) { Page("game", "frame-$it") }
        assertTrue("${outcome.waitedMs}", outcome.waitedMs in SettleController.RESTLESS_MS..1_250)
    }

    @Test fun aPageThatDidNotChangeStillGetsTheWholeWait() {
        val outcome = watch({ it }) { Page("home", "home-1") }
        assertEquals(SettleState.UNCHANGED, outcome.state)
        assertTrue("${outcome.waitedMs}", outcome.waitedMs >= 1_800)
    }

    @Test fun aSlowPageIsNotTakenForAnUnchangedOne() {
        val outcome = watch({ (it - 1_500).coerceAtLeast(0) }) { if (it < 1_500) Page("home", "home-1") else Page("next", "next-1") }
        assertEquals("next", outcome.value!!.fp)
    }

    @Test fun aPageThatIsLoadingIsWaitedForAsBefore() {
        val outcome = watch({ it }) { if (it < 3_000) Page("next", "spin", loading = true) else Page("next", "ready") }
        assertEquals("ready", outcome.value!!.detail)
    }
}
