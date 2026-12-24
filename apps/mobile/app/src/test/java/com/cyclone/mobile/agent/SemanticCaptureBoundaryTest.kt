package com.cyclone.mobile.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SemanticCaptureBoundaryTest {
    private val initial = ObservationSurface("task", 7, "workspace:3", "window:41", 100, 200, 0, 12, 10)
    private fun image(at: Long = 12) = JSONObject().put("sessionId", "task").put("displayId", 7)
        .put("width", 100).put("height", 200).put("capturedAtMonotonicMs", at).put("pngBase64", "fixture")

    @Test fun requestedProfileMustBelongToTheCurrentWorkspaceLease() {
        val plane = com.cyclone.mobile.runtime.session.SessionPlane(
            com.cyclone.mobile.runtime.session.SessionPlaneKind.LAYER2_WORKSPACE, "default-foreground", 0, "work", 3)
        val workspace = com.cyclone.mobile.runtime.workspaces.Workspace("work", "Work", "example.app", 10)
        val holder = com.cyclone.mobile.runtime.workspaces.WorkspaceLease("work", 3)
        assertEquals(10, SemanticCaptureBoundary.workspaceProfile(plane, holder, workspace))
        for (stale in listOf(null, holder.copy(generation = 4), holder.copy(workspaceId = "other"))) {
            try { SemanticCaptureBoundary.workspaceProfile(plane, stale, workspace); fail("Foreign lease accepted") }
            catch (_: CaptureChanged) { }
        }
        assertNull(SemanticCaptureBoundary.workspaceProfile(plane.copy(workspaceId = null, workspaceGeneration = null), null, null))
    }

    @Test fun animatingAccessibilityOverlayDoesNotChangeTaskWindowIdentity() {
        val task = com.cyclone.mobile.UiWindowSnapshot(41, "private title", 1, 0, true, true, com.cyclone.mobile.UiBounds(0, 0, 100, 200))
        val overlay = task.copy(id = 42, type = 4, layer = 9)
        val synthetic = task.copy(id = 0x0C4C0E)
        val before = SemanticCaptureBoundary.windowSignature(listOf(task, overlay, synthetic))
        val after = SemanticCaptureBoundary.windowSignature(listOf(overlay.copy(bounds = com.cyclone.mobile.UiBounds(80, 10, 100, 30)), task))
        assertEquals(before, after)
        assertFalse(before.contains("private"))
        var surface = initial.copy(windowSignature = before)
        var captures = 0
        val captured = SemanticCaptureBoundary.capture({ surface }, {
            captures++; surface = surface.copy(windowSignature = after); "tree"
        }, clock = { 10L })
        assertEquals(1, captures); assertEquals("tree", captured.semantic)
    }

    @Test fun aReadThatChangedOnceIsRetriedInPlace() {
        // Alpha 109: the first traversal races a change, the second sees a still screen and is returned.
        var stamp = initial; var traversals = 0; var settles = 0; var now = 0L
        val captured = SemanticCaptureBoundary.captureRetrying({ stamp }, {
            traversals++; if (traversals == 1) stamp = stamp.copy(revision = stamp.revision + 1); "tree$traversals"
        }, clock = { now += 50; now }, settle = { settles++ })
        assertEquals("tree2", captured.semantic)
        assertEquals(2, traversals); assertEquals(2, settles)
    }

    @Test fun aScreenWhoseContentNeverHoldsStillIsReadOnTheLastTry() {
        // Alpha 144: an autoplay feed changes its content during every read; the last try accepts it (field test 143).
        var stamp = initial; var traversals = 0; var now = 0L
        val captured = SemanticCaptureBoundary.captureRetrying({ stamp }, { traversals++; stamp = stamp.copy(revision = stamp.revision + 1); "tree" },
            clock = { now += 10; now })
        assertEquals("tree", captured.semantic)
        assertEquals(3, traversals)
        // A caller can still ask for the strict read.
        stamp = initial; traversals = 0; now = 0L
        try {
            SemanticCaptureBoundary.captureRetrying({ stamp }, { traversals++; stamp = stamp.copy(revision = stamp.revision + 1); "tree" },
                clock = { now += 10; now }, tolerateOnLastTry = false)
            fail("A strict read accepted a screen that never holds still")
        } catch (_: CaptureChanged) { }
        assertEquals(3, traversals)
    }

    @Test fun aWindowThatKeepsChangingStillFailsAfterTheRetriesOrTheBudget() {
        var stamp = initial; var traversals = 0; var now = 0L
        try {
            SemanticCaptureBoundary.captureRetrying({ stamp }, { traversals++; stamp = stamp.copy(windowSignature = "w$traversals"); "tree" },
                clock = { now += 10; now })
            fail("A window set that never holds still was accepted")
        } catch (_: CaptureChanged) { }
        assertEquals(3, traversals)
        stamp = initial; traversals = 0; now = 0L
        try {
            SemanticCaptureBoundary.captureRetrying({ stamp }, { traversals++; stamp = stamp.copy(windowSignature = "w$traversals"); "tree" },
                clock = { now += 1_000; now })
            fail("Retried past the time budget")
        } catch (_: CaptureChanged) { }
        assertEquals(1, traversals)
    }

    @Test fun oneTraversalAndMeasuredImageServeTheBundle() {
        var now = 10L; var captures = 0; var images = 0; var samples = 0
        val captured = SemanticCaptureBoundary.capture({ samples++; initial },
            { captures++; now = 11; "tree" }, { images++; now = 13; image() }, { now })
        assertEquals(1, captures); assertEquals(1, images); assertEquals(3, samples)
        assertEquals(10, captured.startMs); assertEquals(11, captured.endMs)
        assertEquals(11L, captured.imageStartMs); assertEquals(13L, captured.imageEndMs)
        assertTrue(captured.image!!.getBoolean("available"))
        assertEquals("same_generation", captured.image.getString("association"))
    }

    @Test fun pageWindowRotationDisplayProfileAndScopeRacesDoNotPublishOrCapturePixels() {
        val changes = listOf(initial.copy(revision = 13), initial.copy(windowSignature = "window:42"),
            initial.copy(rotation = 2), initial.copy(displayId = 8), initial.copy(profileId = 11),
            initial.copy(scope = "workspace:4"), initial.copy(width = 200, height = 100), initial.copy(sessionId = "other"))
        changes.forEach { changed ->
            var stamp = initial; var captures = 0; var images = 0; var publishes = 0
            try {
                SemanticCaptureBoundary.capture({ stamp }, { captures++; stamp = changed; "tree" },
                    { images++; image() }, { 10L })
                publishes++
                fail("Expected capture invalidation")
            } catch (_: CaptureChanged) { }
            assertEquals(1, captures); assertEquals(0, images); assertEquals(0, publishes)
        }
    }

    @Test fun screenshotFailurePreservesValidSemanticEvidenceAndRedactsDetails() {
        val captured = SemanticCaptureBoundary.capture({ initial }, { "tree" },
            { error("private screenshot path and screen text") }, { 10L })
        assertEquals("tree", captured.semantic)
        assertFalse(captured.image!!.getBoolean("available"))
        assertEquals("SCREENSHOT_FAILED", captured.image.getString("errorCode"))
        assertFalse(captured.image.toString().contains("private"))
    }

    @Test fun cancellationDuringImageCaptureCannotPublishAValidBundle() {
        var published = false
        try {
            SemanticCaptureBoundary.capture({ initial }, { "tree" },
                { throw java.util.concurrent.CancellationException("stopped") }, { 10L })
            published = true
        } catch (_: java.util.concurrent.CancellationException) { }
        assertFalse(published)
    }

    @Test fun screenshotRaceInvalidatesTreeAsWellAsImage() {
        var stamp = initial; var captures = 0
        try {
            SemanticCaptureBoundary.capture({ stamp }, { captures++; "tree" },
                { stamp = initial.copy(rotation = 2); image() }, { 12L })
            fail("Expected invalidation after pixels")
        } catch (_: CaptureChanged) { }
        assertEquals(1, captures)
    }

    @Test fun staleDelayedWrongScopeAndWrongGeometryImagesAreUnavailable() {
        val cases = listOf(image(9) to 13L, image() to 1511L, image().put("displayId", 8) to 13L,
            image().put("width", 200) to 13L, image().put("capturedAtMonotonicMs", JSONObject.NULL) to 13L)
        cases.forEach { (pixels, end) ->
            var now = 10L
            val captured = SemanticCaptureBoundary.capture({ initial }, { "tree" }, { now = end; pixels }, { now })
            assertEquals("tree", captured.semantic)
            assertFalse(captured.image!!.getBoolean("available"))
            assertFalse(captured.image.has("pngBase64"))
        }
    }

    @Test fun stableSemanticCaptureNeedsNoImageAndNoProjectionCalls() {
        var captures = 0
        val captured = SemanticCaptureBoundary.capture({ initial }, { captures++; "tree" }, clock = { 10L })
        repeat(5) { assertEquals("tree", captured.semantic) }
        assertEquals(1, captures); assertNull(captured.image)
        assertNull(captured.imageStartMs); assertNull(captured.imageEndMs)
    }

    @Test fun onlyTheMappersLastAttemptToleratesAContentOnlyChange() {
        var surface = initial
        val animating = { surface = surface.copy(revision = surface.revision + 1); "tree" }
        try { SemanticCaptureBoundary.capture({ surface }, animating, clock = { 10L }); fail("A moving screen was accepted") } catch (_: CaptureChanged) { }
        val captured = SemanticCaptureBoundary.capture({ surface }, animating, clock = { 10L }, tolerateContentChange = true)
        assertEquals("tree", captured.semantic)
        // A window, size or scope change is never tolerated.
        val resized = { surface = surface.copy(revision = surface.revision + 1, width = 101); "tree" }
        try { SemanticCaptureBoundary.capture({ surface }, resized, clock = { 10L }, tolerateContentChange = true); fail("A resized screen was accepted") } catch (_: CaptureChanged) { }
    }

    @Test fun aLongPageDoesNotUseUpTheTimeItsPictureMayTake() {
        var now = 10L
        val captured = SemanticCaptureBoundary.capture({ initial }, { now = 1_900L; "tree" }, { now = 2_300L; image(1_950) }, { now })
        assertTrue(captured.image!!.getBoolean("available"))
    }

    @Test fun aMovingPageKeepsItsPictureOnTheLastTryOnly() {
        fun attempt(tolerate: Boolean, change: (ObservationSurface) -> ObservationSurface): CapturedSemantic<String> {
            var stamp = initial
            return SemanticCaptureBoundary.capture({ stamp }, { "tree" }, { stamp = change(stamp); image() }, { 12L }, tolerateContentChange = tolerate)
        }
        val moved: (ObservationSurface) -> ObservationSurface = { it.copy(revision = it.revision + 1) }
        try { attempt(false, moved); fail("a moving page was taken at the first try") } catch (_: CaptureChanged) { }
        val captured = attempt(true, moved)
        assertTrue(captured.image!!.getBoolean("available"))
        assertEquals("same_windows", captured.image.getString("association"))
        try { attempt(true) { it.copy(windowSignature = "window:42") }; fail("another window") } catch (_: CaptureChanged) { }
    }

    @Test fun aPictureThatCameTooLateSaysHowLate() {
        var now = 10L
        val captured = SemanticCaptureBoundary.capture({ initial }, { "tree" }, { now = 3_000L; image(20) }, { now })
        assertEquals("IMAGE_CAPTURE_SKEW", captured.image!!.getString("errorCode"))
        assertEquals(2_990L, captured.image.getLong("tookMs"))
    }

    @Test fun aQuickPictureIsCalledWhatItIs() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertEquals("image/jpeg", com.cyclone.mobile.capture.ShotFile.mime(jpeg))
        assertEquals("image/jpeg", com.cyclone.mobile.capture.ShotFile.mimeOfBase64(java.util.Base64.getEncoder().encodeToString(jpeg)))
        assertEquals("image/png", com.cyclone.mobile.capture.ShotFile.mime(byteArrayOf(0x89.toByte(), 0x50, 0x4E)))
        assertEquals("image/png", com.cyclone.mobile.capture.ShotFile.mime(null))
    }

    @Test fun aPageThatIsStillSlidingInIsWaitedForAndIsNotAnotherPage() {
        fun window(id: Int, l: Int, r: Int, active: Boolean = true, t: Int = 0, b: Int = 2400, type: Int = 1) =
            com.cyclone.mobile.UiWindowSnapshot(id, "", type, 0, active, active, com.cyclone.mobile.UiBounds(l, t, r, b))
        assertEquals("346@9,0", SemanticCaptureBoundary.stillArriving(listOf(window(346, 9, 1089)), 1080, 2400))
        assertNull(SemanticCaptureBoundary.stillArriving(listOf(window(346, 0, 1080)), 1080, 2400))
        assertNull("the page that leaves", SemanticCaptureBoundary.stillArriving(listOf(window(346, 0, 1080), window(345, -300, 780, active = false)), 1080, 2400))
        assertNull("a bar or a keyboard", SemanticCaptureBoundary.stillArriving(listOf(window(9, 0, 1080, t = 1500, b = 2500, type = 2)), 1080, 2400))
        assertNull("a small bubble at the edge", SemanticCaptureBoundary.stillArriving(listOf(window(9, 1000, 1160, t = 900, b = 1060)), 1080, 2400))

        assertEquals("between two pages", SemanticCaptureBoundary.NOBODY, SemanticCaptureBoundary.stillArriving(listOf(window(345, 0, 1080, active = false)), 1080, 2400))

        val sliding = SemanticCaptureBoundary.windowSignature(listOf(window(346, 9, 1089)))
        val there = SemanticCaptureBoundary.windowSignature(listOf(window(346, 0, 1080)))
        assertNotEquals(sliding, there)
        assertTrue(SemanticCaptureBoundary.sameWindows(sliding, there))
        assertFalse(SemanticCaptureBoundary.sameWindows(there, SemanticCaptureBoundary.windowSignature(listOf(window(347, 0, 1080)))))
        fun withKeyboard(top: Int) = SemanticCaptureBoundary.windowSignature(listOf(window(346, 0, 1080), window(9, 0, 1080, active = false, t = top, type = 2)))
        assertTrue(SemanticCaptureBoundary.sameWindows(withKeyboard(1500), withKeyboard(1500)))
        assertFalse("a keyboard that came up further", SemanticCaptureBoundary.sameWindows(withKeyboard(2000), withKeyboard(1500)))
        assertFalse("a dialog", SemanticCaptureBoundary.sameWindows(there,
            SemanticCaptureBoundary.windowSignature(listOf(window(346, 0, 1080, active = false), window(350, 100, 980, t = 800, b = 1600)))))
    }

    @Test fun thePageUnderCyclonesOwnBarIsTheOneInUse() {
        fun window(id: Int, type: Int, layer: Int, used: Boolean, t: Int = 0, b: Int = 2400) =
            com.cyclone.mobile.UiWindowSnapshot(id, "", type, layer, used, used, com.cyclone.mobile.UiBounds(0, t, 1080, b))
        fun app(used: Boolean) = window(41, 1, 0, used)
        fun bar(used: Boolean) = window(70, 4, 2, used, t = 1909, b = 2319)
        val ordinary = SemanticCaptureBoundary.windowSignature(listOf(app(true), bar(false)))
        assertEquals("the bar has the keyboard", ordinary, SemanticCaptureBoundary.windowSignature(listOf(app(false), bar(true))))
        assertEquals("the moment between the two", ordinary, SemanticCaptureBoundary.windowSignature(listOf(app(false), bar(false))))
        assertEquals(41, SemanticCaptureBoundary.pageInUse(listOf(window(40, 1, 0, false), window(41, 1, 1, false), bar(true))).single { it.type == 1 && it.active && it.focused }.id)

        val menu = listOf(app(false), window(44, 1, 3, false, t = 472, b = 622), bar(true))
        assertEquals("the page, not the small menu over it", 41, SemanticCaptureBoundary.pageInUse(menu).single { it.type == 1 && it.active }.id)
        val shade = listOf(app(false), bar(false), window(7, 3, 5, true))
        assertEquals("Android's own panel is in use, not the page", shade, SemanticCaptureBoundary.pageInUse(shade))
        val changing = listOf(app(false))
        assertEquals("without the bar nothing is guessed", changing, SemanticCaptureBoundary.pageInUse(changing))
        assertNotEquals("another page is another page", ordinary, SemanticCaptureBoundary.windowSignature(listOf(window(42, 1, 0, false), bar(true))))
    }

    @Test fun onlyAPageThatSaysAndOffersNothingIsReadAgain() {
        fun node(text: String = "", clickable: Boolean = false, scrollable: Boolean = false, description: String = "") = com.cyclone.mobile.UiNodeSnapshot(
            "n", "0", null, emptyList(), 0, 1, "android.widget.FrameLayout", "container", text, description, "app:id/content",
            com.cyclone.mobile.UiBounds(0, 0, 1080, 2400), clickable = clickable, longClickable = false, editable = false, scrollable = scrollable,
            enabled = true, selected = false, checked = false, checkable = false, focused = false, focusable = false, visibleToUser = true)
        assertTrue(SemanticCaptureBoundary.tellsNothing(emptyList()))
        assertTrue(SemanticCaptureBoundary.tellsNothing(listOf(node(), node())))
        for (one in listOf(node("Home"), node(clickable = true), node(scrollable = true), node(description = "Back")))
            assertFalse("$one", SemanticCaptureBoundary.tellsNothing(listOf(node(), one)))
    }

    @Test fun theGripsOfSelectedWordsAreNotAnotherPage() {
        fun window(id: Int, l: Int, t: Int, r: Int, b: Int, active: Boolean = false) =
            com.cyclone.mobile.UiWindowSnapshot(id, "", 1, if (active) 0 else 1, active, active, com.cyclone.mobile.UiBounds(l, t, r, b))
        val page = window(41, 0, 0, 1080, 2400, active = true)
        val alone = SemanticCaptureBoundary.windowSignature(listOf(page))
        assertEquals(alone, SemanticCaptureBoundary.windowSignature(listOf(page, window(50, 26, 2174, 142, 2232), window(51, 178, 2174, 294, 2232))))
        assertNotEquals("a menu is", alone, SemanticCaptureBoundary.windowSignature(listOf(page, window(52, 100, 300, 700, 900))))
        assertNotEquals("a small window in use is", alone, SemanticCaptureBoundary.windowSignature(listOf(page, window(53, 26, 2174, 142, 2232, active = true))))
    }
}
