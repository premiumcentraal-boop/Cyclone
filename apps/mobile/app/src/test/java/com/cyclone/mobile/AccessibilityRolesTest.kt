package com.cyclone.mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AccessibilityRolesTest {
    @Test fun passiveSkillSheetDoesNotMoveItsDescriptionsOntoTheRunButton() {
        val sheet = node("sheet", "0", null, listOf("description", "run"), "", "generic")
        val description = node("description", "0/0", "sheet", emptyList(), "Nothing: it does not send, delete or pay. Verify my own profile.", "text")
        val run = node("run", "0/1", "sheet", listOf("run-label"), "", "button", clickable = true, className = "android.widget.Button")
        val label = node("run-label", "0/1/0", "run", emptyList(), "Run skill", "text")
        val folded = AccessibilityRoles.foldTalkBackHosts(listOf(sheet, description, run, label))
        assertEquals("Run skill", folded.first { it.id == "run" }.text)
        assertEquals(description.text, folded.first { it.id == "description" }.text)
        assertFalse(folded.first { it.id == "sheet" }.clickable)
        assertEquals("run", AccessibilityRoles.resolveActivationTarget(folded, folded.first { it.id == "run-label" }).id)
        assertNull(com.cyclone.mobile.policy.GateClassifier.classify("phone.click", listOf(folded.first { it.id == "run" }.text)))
    }

    @Test fun passiveLayoutsDoNotMoveSelectedTabLabelsOrConsequencesOntoSiblingButtons() {
        val group = node("group", "0", null, listOf("selected", "skills", "send"), "", "generic")
        val selected = node("selected", "0/0", "group", listOf("apps-label"), "", "generic", selected = true)
        val apps = node("apps-label", "0/0/0", "selected", emptyList(), "Apps", "text")
        val skills = node("skills", "0/1", "group", listOf("skills-label"), "", "button", clickable = true)
        val skillsLabel = node("skills-label", "0/1/0", "skills", emptyList(), "Skills", "text")
        val send = node("send", "0/2", "group", listOf("send-label"), "", "button", clickable = true)
        val sendLabel = node("send-label", "0/2/0", "send", emptyList(), "Send", "text")
        val folded = AccessibilityRoles.foldTalkBackHosts(listOf(group, selected, apps, skills, skillsLabel, send, sendLabel))
        assertEquals("Skills", folded.first { it.id == "skills" }.text)
        assertEquals("Send", folded.first { it.id == "send" }.text)
        assertFalse(folded.first { it.id == "selected" }.clickable)
        assertEquals(com.cyclone.mobile.policy.GateClass.SEND,
            com.cyclone.mobile.policy.GateClassifier.classify("phone.click", listOf(folded.first { it.id == "send" }.text)))
    }

    /** The Pixel run of 27 December 2026: a list of apps with "Personal" and three times "Work" above it, the second one open. */
    private fun tabs(open: Int, vararg names: String): List<UiNodeSnapshot> = buildList {
        add(node("bar", "0/0", null, names.indices.map { "t$it" }, "", "generic"))
        names.forEachIndexed { i, name ->
            add(node("t$i", "0/0/$i", "bar", listOf("w$i"), "", "generic", clickable = i != open, selected = i == open))
            add(node("w$i", "0/0/$i/0", "t$i", emptyList(), name, "text", className = "android.widget.TextView"))
        }
    }
    private fun pageOf(nodes: List<UiNodeSnapshot>) = com.cyclone.mobile.applearner.PageSignatureEngine.fromSnapshot(JSONObject()
        .put("package", "com.android.settings").put("class", "android.widget.FrameLayout")
        .put("nodes", org.json.JSONArray().also { all -> nodes.forEach { all.put(it.toJson()) } }))

    @Test fun theOpenTabNamesThePageAndNeverOneThatIsNotOpen() {
        val work = AccessibilityRoles.foldTalkBackHosts(tabs(1, "Personal", "Work", "Work", "Work"))
        val open = work.first { it.id == "t1" }
        assertEquals("tab", open.role); assertEquals("Work", open.text)
        assertFalse("it still can't be pressed", open.clickable)
        assertEquals("Work", pageOf(work).title)
        assertTrue("the model gets to see it among the controls", pageOf(work).controls.any { it.role == "tab" && it.label == "Work" })
        assertEquals("Personal", pageOf(AccessibilityRoles.foldTalkBackHosts(tabs(0, "Personal", "Work", "Work", "Work"))).title)
        assertFalse("another tab is another page", pageOf(work).structuralKey ==
            pageOf(AccessibilityRoles.foldTalkBackHosts(tabs(0, "Personal", "Work", "Work", "Work"))).structuralKey)
    }

    @Test fun aChosenThingThatIsNoTabGetsNoName() {
        fun role(nodes: List<UiNodeSnapshot>) = AccessibilityRoles.foldTalkBackHosts(nodes).first { it.id == "t1" }.role
        assertEquals("tab", role(tabs(1, "Personal", "Work")))
        assertEquals("nothing beside it can be pressed", "generic", role(tabs(1, "Personal", "Work").map { it.copy(clickable = false, actions = emptyList()) }))
        assertEquals("two chosen: a selection", "generic", role(tabs(1, "A", "B", "C").map { if (it.id == "t2") it.copy(selected = true) else it }))
        assertEquals("under each other: a list with one row chosen", "generic", role(tabs(1, "A", "B").map {
            if (it.id == "t1") it.copy(bounds = UiBounds(0, 500, 100, 600)) else it }))
        assertEquals("an open one that can be pressed keeps its own way", "button", role(tabs(1, "A", "B").map { if (it.id == "t1") it.copy(clickable = true, actions = listOf("ACTION_CLICK")) else it }))
    }

    @Test
    fun inferRoleEmitsTabForTabLayoutAndSelectedClockTab() {
        assertEquals(
            "tab",
            AccessibilityRoles.inferRole(
                className = "com.google.android.material.tabs.TabLayout.TabView",
                clickable = true,
                selected = true,
                text = "Timer",
            ),
        )
        assertEquals(
            "tab",
            AccessibilityRoles.inferRole(
                className = "android.widget.TextView",
                clickable = true,
                selected = true,
                text = "Alarm",
                parentClassName = "com.google.android.material.tabs.TabLayout",
            ),
        )
        assertFalse(
            AccessibilityRoles.inferRole(
                className = "android.widget.TextView",
                text = "Timer",
            ) == "tab",
        )
    }

    @Test
    fun foldTalkBackHostsPromotesDescendantLabelOntoClickableRow() {
        val host = node("host", "0/1", null, listOf("leaf"), "", "generic", clickable = true, className = "androidx.preference.Preference")
        val leaf = node("leaf", "0/1/0", "host", emptyList(), "Network & internet", "text", clickable = false)
        val folded = AccessibilityRoles.foldTalkBackHosts(listOf(host, leaf))
        val promoted = folded.first { it.id == "host" }
        assertEquals("Network & internet", promoted.text)
        assertTrue(promoted.clickable)
        assertEquals("row", promoted.role)
        assertEquals("host", AccessibilityRoles.resolveActivationTarget(folded, promoted).id)
    }

    @Test
    fun emptySelectorIsHardError() {
        val snap = UiSnapshot(
            packageName = "com.test",
            className = "Act",
            screenWidth = 100,
            screenHeight = 100,
            timestampMs = 1,
            fingerprint = "fp",
            controller = "agent",
            windows = emptyList(),
            nodes = listOf(node("top", "0", null, emptyList(), "chrome", "text")),
        )
        val empty = ElementSelector.fromJson(JSONObject())
        assertTrue(empty.isEmpty())
        try {
            SelectorEngine.resolve(snap, empty, 8)
            fail("empty selector must hard-error")
        } catch (error: EmptySelectorException) {
            assertTrue(error.message!!.contains("empty selector"))
        }
        val ignoredId = ElementSelector.fromJson(JSONObject().put("id", "semantic:obs:x"))
        assertTrue(ignoredId.isEmpty())
    }

    @Test
    fun navigateUpEvidenceDoesNotForceLabelIntoSelectorText() {
        val evidence = JSONObject()
            .put("label", "Navigate up")
            .put("role", "button")
            .put("clickable", true)
            .put("contentDescription", "Navigate up")
            .put("selector", JSONObject().put("contentDescription", "Navigate up").put("role", "button"))
        val selector = ObservationSelectorLookup.fromEvidence(evidence, "semantic:obs:up")
        assertEquals(null, selector.text)
        assertEquals("Navigate up", selector.contentDescription)
        assertEquals("button", selector.role)
    }

    @Test
    fun filesRowFoldKeepsFilenameAheadOfDateAndSize() {
        val host = node("row", "0/1", null, listOf("name", "date", "size"), "", "generic", clickable = true)
        val name = node("name", "0/1/0", "row", emptyList(), "Cyclone-3.6.0-beta.2.apk", "text")
        val date = node("date", "0/1/1", "row", emptyList(), "Tue, 01 Sept", "text")
        val size = node("size", "0/1/2", "row", emptyList(), "69,98 MB • 2 days ago", "text")
        val folded = AccessibilityRoles.foldTalkBackHosts(listOf(host, name, date, size))
        val promoted = folded.first { it.id == "row" }
        assertTrue(promoted.text.contains("Cyclone-3.6.0-beta.2.apk"))
        assertTrue(promoted.clickable)
        assertTrue("ACTION_CLICK" in promoted.actions)
    }

    @Test
    fun aRowIsNamedByItsTitleBeforeItsExplanation() {
        val host = node("row", "0/1", null, listOf("title", "summary"), "", "generic", clickable = true)
        val title = node("title", "0/1/0", "row", emptyList(), "Apps", "text")
        val summary = node("summary", "0/1/1", "row", emptyList(), "Assistant, recent apps, default apps", "text")
        val folded = AccessibilityRoles.foldTalkBackHosts(listOf(host, title, summary))
        assertEquals("Apps Assistant, recent apps, default apps", folded.first { it.id == "row" }.text)
        assertEquals("Invoice.pdf Yesterday", AccessibilityRoles.joinHostLabels(listOf("Yesterday", "Invoice.pdf")))
        assertEquals("Anna 12 Dec", AccessibilityRoles.joinHostLabels(listOf("12 Dec", "Anna")))

        // A name saved while the longest words still led finds the same row; other words never do.
        val screen = UiSnapshot("com.test", "Act", 100, 100, 1, "fp", "agent", emptyList(), folded)
        fun found(text: String) = SelectorEngine.resolve(screen, ElementSelector.fromJson(JSONObject().put("text", text)), 8).map { it.node.id }
        assertEquals("row", found("Assistant, recent apps, default apps Apps").first())
        assertTrue("row" !in found("Assistant, recent apps"))
    }

    @Test
    fun filesRowFilenameRefActivatesButtonSiblingNotGenericHost() {
        val parent = node(
            "row", "0/1", null, listOf("name", "open"), "", "generic",
            clickable = true, actions = emptyList(),
        )
        val name = node("name", "0/1/0", "row", emptyList(), "Cyclone-3.6.0-beta.2.apk", "text")
        val open = node(
            "open", "0/1/1", "row", emptyList(), "Cyclone-3.6.0-beta.2.apk", "button",
            clickable = true, className = "android.widget.Button",
            actions = listOf("ACTION_CLICK"),
        )
        val folded = AccessibilityRoles.foldTalkBackHosts(listOf(parent, name, open))
        val foldedParent = folded.first { it.id == "row" }
        val foldedButton = folded.first { it.id == "open" }
        assertTrue(foldedButton.text.contains("Cyclone-3.6.0-beta.2.apk"))
        assertTrue("ACTION_CLICK" in foldedButton.actions)
        assertTrue(foldedButton.clickable)
        assertFalse(foldedParent.clickable)
        assertFalse("ACTION_CLICK" in foldedParent.actions)

        val fromParent = AccessibilityRoles.resolveActivationTarget(folded, foldedParent)
        assertEquals("open", fromParent.id)
        val fromName = AccessibilityRoles.resolveActivationTarget(folded, folded.first { it.id == "name" })
        assertEquals("open", fromName.id)
        val fromButton = AccessibilityRoles.resolveActivationTarget(folded, foldedButton)
        assertEquals("open", fromButton.id)

        val advertisedParent = node(
            "row2", "0/2", null, listOf("name2", "open2"), "Cyclone-3.6.0-beta.2.apk", "generic",
            clickable = true, actions = listOf("ACTION_CLICK"),
        )
        val name2 = node("name2", "0/2/0", "row2", emptyList(), "Cyclone-3.6.0-beta.2.apk", "text")
        val open2 = node(
            "open2", "0/2/1", "row2", emptyList(), "Cyclone-3.6.0-beta.2.apk", "button",
            clickable = true, className = "android.widget.Button",
            actions = listOf("ACTION_CLICK"),
        )
        val advertised = listOf(advertisedParent, name2, open2)
        val filenameRef = advertised.first { it.id == "row2" }
        assertEquals("generic", filenameRef.role)
        val live = AccessibilityRoles.resolveActivationTarget(advertised, filenameRef)
        assertEquals("open2", live.id)
        assertTrue("ACTION_CLICK" in live.actions)
    }

    @Test
    fun calculatorDigitSevenSurvivesFoldAndStaysClickable() {
        val seven = node(
            "seven", "0/2/7", "pad", emptyList(), "7", "button",
            clickable = true, className = "android.widget.Button",
        )
        val folded = AccessibilityRoles.foldTalkBackHosts(listOf(seven))
        assertEquals("7", folded.single().text)
        assertTrue(folded.single().clickable)
        assertEquals("button", folded.single().role)
        assertEquals("seven", AccessibilityRoles.resolveActivationTarget(folded, folded.single()).id)
    }

    @Test
    fun calculatorUnlabeledHostPromotesDigitChild() {
        val host = node("key7", "0/2/7", null, listOf("glyph"), "", "generic", clickable = true)
        val glyph = node("glyph", "0/2/7/0", "key7", emptyList(), "7", "text")
        val folded = AccessibilityRoles.foldTalkBackHosts(listOf(host, glyph))
        assertEquals("7", folded.first { it.id == "key7" }.text)
    }

    @Test
    fun clockTabViewPrefersActivatableAncestorEvenWhenNotClickable() {
        assertEquals(
            "tab",
            AccessibilityRoles.inferRole(
                className = "com.google.android.material.tabs.TabLayout.TabView",
                clickable = false,
                selected = false,
                text = "Alarms",
                actions = listOf("ACTION_CLICK", "ACTION_SELECT"),
            ),
        )
        assertTrue(AccessibilityRoles.isActivatable(false, listOf("ACTION_CLICK")))
        assertTrue(
            AccessibilityRoles.preferClickableAncestor(
                role = "tab",
                nodeClickable = false,
                actions = emptyList(),
            ),
        )
        assertFalse(
            AccessibilityRoles.preferClickableAncestor(
                role = "tab",
                nodeClickable = false,
                actions = listOf("ACTION_SELECT"),
            ),
        )
        val tab = node(
            "tab", "0/4", null, listOf("label"), "", "generic",
            clickable = false, className = "com.google.android.material.tabs.TabLayout.TabView",
            actions = listOf("ACTION_CLICK"), selected = false,
        )
        val label = node("label", "0/4/0", "tab", emptyList(), "Alarms", "text")
        val folded = AccessibilityRoles.foldTalkBackHosts(listOf(tab, label))
        val host = folded.first { it.id == "tab" }
        assertEquals("Alarms", host.text)
        assertEquals("tab", host.role)
        assertTrue(host.clickable)
        assertEquals("tab", AccessibilityRoles.resolveActivationTarget(folded, host).id)
    }

    @Test
    fun unpublishedKeypadStillPublishesOnScreenInteractiveDigits() {
        assertTrue(
            AccessibilityRoles.isPublishedInteractive(
                visibleToUser = false,
                interactive = true,
                boundsWidth = 120,
                boundsHeight = 120,
            ),
        )
        assertFalse(
            AccessibilityRoles.isPublishedInteractive(
                visibleToUser = false,
                interactive = false,
                boundsWidth = 120,
                boundsHeight = 120,
            ),
        )
    }

    private fun node(
        id: String,
        path: String,
        parent: String?,
        children: List<String>,
        text: String,
        role: String,
        clickable: Boolean = false,
        className: String = "android.view.View",
        actions: List<String>? = null,
        selected: Boolean = false,
    ) = UiNodeSnapshot(
        id = id,
        path = path,
        parentId = parent,
        childIds = children,
        depth = path.count { it == '/' },
        windowId = 1,
        className = className,
        role = role,
        text = text,
        contentDescription = "",
        resourceId = "",
        bounds = UiBounds(0, 0, 10, 10),
        clickable = clickable,
        longClickable = false,
        editable = false,
        scrollable = false,
        enabled = true,
        selected = selected,
        checked = false,
        checkable = false,
        focused = false,
        focusable = clickable,
        visibleToUser = true,
        actions = actions ?: if (clickable) listOf("ACTION_CLICK") else emptyList(),
    )

    @Test fun aPageWithNothingToFoldKeepsAllItsElements() {
        // A search page: the way back, the box and the microphone. Nothing to fold, and it was read as an empty page.
        val back = node("back", "0/0", "root", emptyList(), "", "button", clickable = true)
        val box = node("box", "0/1", "root", emptyList(), "Search", "textbox", clickable = true)
        val page = mutableListOf(node("root", "0", null, listOf("back", "box"), "", "generic"), back, box)
        AccessibilityRoles.foldInto(page)
        assertEquals(listOf("root", "back", "box"), page.map { it.id })
        val row = mutableListOf(node("host", "0", null, listOf("leaf"), "", "generic", clickable = true), node("leaf", "0/0", "host", emptyList(), "Wi-Fi", "text"))
        AccessibilityRoles.foldInto(row)
        assertEquals("with something to fold it is folded", listOf("Wi-Fi", "Wi-Fi"), row.map { it.text })
    }
}
