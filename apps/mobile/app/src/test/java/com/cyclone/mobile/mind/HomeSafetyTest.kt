package com.cyclone.mobile.mind

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HomeSafetyTest {
    private val launcher = "com.google.android.apps.nexuslauncher"

    @Test fun `a banking icon on the home screen is refused unless the owner named it`() {
        assertNotNull(HomeSafety.refusal(launcher, "bunq", "turn on the flashlight"))
        assertNotNull(HomeSafety.refusal(launcher, "Google Authenticator", "open WhatsApp"))
        assertNotNull(HomeSafety.refusal(launcher, "Proton Authenticator", "set a timer"))
        assertNull(HomeSafety.refusal(launcher, "bunq", "check my balance in bunq"))
        assertNull(HomeSafety.refusal(launcher, "Rabobank", "open my bank app\nyes, Rabobank"))
        assertNull(HomeSafety.refusal(launcher, "ING Bankieren", "open the bank"))
    }

    @Test fun `ordinary apps and other screens are not affected`() {
        assertNull(HomeSafety.refusal(launcher, "WhatsApp", "anything"))
        assertNull(HomeSafety.refusal(launcher, "Settings", "anything"))
        assertNull(HomeSafety.refusal(launcher, "Bingo Blitz", "anything"))
        assertNull(HomeSafety.refusal("com.android.settings", "Banking apps", "turn on dark mode"))
        assertNull(HomeSafety.refusal(null, "bunq", "x"))
    }

    @Test fun `an emergency home page does not make its whole app a home screen`() {
        org.junit.Assert.assertEquals(setOf(launcher), HomeSafety.homesOf(listOf(launcher to 0, "com.android.settings" to -1000)))
        org.junit.Assert.assertEquals(setOf(launcher, "com.other.home"), HomeSafety.homesOf(listOf(launcher to 0, "com.other.home" to 0, "x" to -1)))
        org.junit.Assert.assertEquals("nothing better there", setOf("only.one"), HomeSafety.homesOf(listOf("only.one" to -1000)))
        org.junit.Assert.assertEquals(emptySet<String>(), HomeSafety.homesOf(emptyList()))
    }
}
