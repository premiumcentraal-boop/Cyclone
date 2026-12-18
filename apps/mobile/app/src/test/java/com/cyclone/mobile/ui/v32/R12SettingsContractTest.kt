package com.cyclone.mobile.ui.v32

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class R12SettingsContractTest {
    private val source = sequenceOf(
        File("src/main/java/com/cyclone/mobile/ui/v32/CycloneSettings426.kt"),
        File("apps/mobile/app/src/main/java/com/cyclone/mobile/ui/v32/CycloneSettings426.kt"),
    ).first { it.isFile }.readText()

    @Test fun groupedNavigationKeepsTargetsAndOnlyOnePriorityCard() {
        val root = source.substringAfter("private fun Settings426Root(").substringBefore("private fun V5PhoneControlCard(")
        assertTrue(root.contains("if (phoneAttention == null)"))
        assertTrue(root.contains("item(key = \"setup-progress\")"))
        assertTrue(root.contains("phoneAttention != null && it.id == \"Phone control\""))
        listOf("Intelligence", "Voice", "Phone", "Look", "Your data", "Connections").forEach {
            assertTrue(source.contains("\"$it\" to listOf("))
        }
        assertFalse(source.contains("\"Appearance\" to listOf("))
    }

    @Test fun settingsKeepsAccessibleHierarchyAndQuietStaticContentMaterial() {
        val material = source.substringAfter("private fun V5SettingsGroup(").substringBefore("internal fun Settings426Surface(")
        assertTrue(material.contains("Brush.verticalGradient("))
        assertFalse(material.contains(".askGlass("))
        val row = source.substringAfter("private fun Settings426ListRow(").substringBefore("private fun ModelApi426Card(")
        assertTrue(row.contains("heightIn(min = 60.dp)"))
        assertTrue(row.contains("Modifier.size(48.dp)"))
        assertTrue(source.contains("semantics { heading() }"))
    }

    @Test fun compactCopyKeepsConsentAndPrivacyWarnings() {
        assertTrue(source.contains("Screen sharing asks every session"))
        assertTrue(source.contains("Never for banking or payments."))
        assertTrue(source.contains("final sends still require confirmation."))
        assertTrue(source.contains("DeleteAllDataScreen::class.java"))
    }

    @Test fun highContrastActsAsAnAccentAndNotAPrivacyHero() {
        val privacy = source.substringAfter("\"Privacy & safety\" -> {").substringBefore("\"About\" -> item")
        assertTrue(privacy.contains("\"Always on\""))
        assertTrue(privacy.contains("DeleteAllDataScreen::class.java"))
        assertFalse(privacy.contains("focus = true"))
        assertTrue(source.contains("else Color(0x34404489)"))
    }
}
