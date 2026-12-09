package com.cyclone.mobile.ui.v32

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class Alpha4SettingsContractTest {
    @Test fun activeModelAndReasoningPrecedeCatalogWithOneSearchEntryAndLegacyRouteAlias() {
        val settings = source("CycloneSettings426.kt")
        val modelApi = settings.substringAfter("private fun ModelApi426Card(")
            .substringBefore("private fun Permissions426Card")
        assertTrue(modelApi.indexOf("CycloneModelIntelligencePanel(") in 0 until modelApi.indexOf("CycloneOpenRouterCatalog("))
        assertTrue(modelApi.contains("apiControlsAfterModels = true"))
        assertTrue(modelApi.contains("OpenRouterCatalogStore.reasoningSelection(context, active)"))
        assertTrue(settings.contains("if (section == \"Default intelligence\") \"Model & API\" else section"))
        assertFalse(settings.contains("Settings426Row(\"Default intelligence\""))
        assertTrue(settings.contains("Settings426Row(\"User notes\""))
        val search = source("search/CycloneSearch.kt")
        assertFalse(search.contains("entry(\"Default intelligence\""))
        assertTrue(search.contains("\"default intelligence\", \"reasoning\""))
    }

    @Test fun recommendationIsOnlyPresentationAndSwitchKeepsSelectedCallback() {
        val settings = source("CycloneSettings426.kt")
        val autonomy = settings.substringAfter("\"Phone autonomy\" -> item")
            .substringBefore("\"User notes\" -> item")
        assertTrue(autonomy.contains("selectable(current, role = Role.RadioButton"))
        assertTrue(autonomy.contains("CycloneAiAccessProfileStore.write(context, profile)"))
        assertTrue(autonomy.contains("if (profile == CycloneAiAccessProfile.FULL)"))
        assertTrue(autonomy.contains("final send actions still require confirmation"))
        val toggle = source("CycloneLiquidSelectors.kt").substringAfter("internal fun CycloneLiquidToggle(")
            .substringBefore("/**")
        assertTrue(toggle.contains("Switch("))
        assertTrue(toggle.contains("onCheckedChange = onCheckedChange"))
        assertFalse(toggle.contains("CycloneLiquidSelectionLens"))
    }

    private fun source(name: String): String {
        val path = "src/main/java/com/cyclone/mobile/ui/v32/$name"
        return sequenceOf(File(path), File("apps/mobile/app/$path")).first { it.isFile }.readText()
    }
}
