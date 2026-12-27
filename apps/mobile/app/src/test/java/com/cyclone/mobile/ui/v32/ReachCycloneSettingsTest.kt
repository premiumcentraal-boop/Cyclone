package com.cyclone.mobile.ui.v32

import com.cyclone.mobile.link.PhoneLinkRuntime
import com.cyclone.mobile.ui.overlay.AssistChoice
import com.cyclone.mobile.ui.v32.search.CycloneSearch
import com.cyclone.mobile.ui.v32.search.SettingsIndex
import org.junit.Assert.assertEquals
import org.junit.Test

/** The two settings the owner could not find on 27 December 2026: the PC link and what the assistant button opens. */
class ReachCycloneSettingsTest {
    @Test fun theRowSaysWhatHoldingTheButtonDoes() {
        assertEquals("Not set up", AssistChoice.label(assistant = false, voice = true))
        assertEquals("Ask bar", AssistChoice.label(assistant = true, voice = false))
        assertEquals("Start talking", AssistChoice.label(assistant = true, voice = true))
    }

    @Test fun theRowSaysHowTheLinkStands() {
        assertEquals("Off", PhoneLinkRuntime.label(on = false, paired = true, wifi = true, linked = false))
        assertEquals("No PC yet", PhoneLinkRuntime.label(on = true, paired = false, wifi = true, linked = false))
        assertEquals("Cable only", PhoneLinkRuntime.label(on = true, paired = true, wifi = false, linked = false))
        assertEquals("Wi-Fi on", PhoneLinkRuntime.label(on = true, paired = true, wifi = true, linked = false))
        assertEquals("Linked over Wi-Fi", PhoneLinkRuntime.label(on = true, paired = true, wifi = true, linked = true))
    }

    @Test fun searchFindsBothByTheWordsPeopleUse() {
        listOf("telepathic", "wifi", "gateway", "pc").forEach { assertEquals(it, "PC Gateway", first(it)) }
        listOf("power button", "home button", "assistant", "floating").forEach { assertEquals(it, "Assistant button", first(it)) }
    }

    /** Android closes a request for the assistant role without a word, so no button may lead there. */
    @Test fun nothingAsksAndroidForARoleItNeverGives() {
        val asked = java.io.File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .filter { "createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)" in it.readText() }.map { it.name }.toList()
        assertEquals(emptyList<String>(), asked)
    }

    /** This window can open the microphone. Without the permission any app could start it, and "Start talking" would not be safe. */
    @Test fun onlyAndroidItselfCanOpenTheAssistantWindow() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        val window = manifest.substringAfter("android:name=\".AssistActivity\"").substringBefore("</activity>")
        assertEquals(true, "android:permission=\"android.permission.INTERACT_ACROSS_USERS_FULL\"" in window)
    }

    private fun first(words: String) = CycloneSearch.search(words, SettingsIndex.items).first().hits.first().item.target
}
