package com.cyclone.mobile.mind

import com.cyclone.mobile.mind.workspace.WorkspaceSpecs
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class MindToolCatalogTest {
    @Test fun theToolboxExposesOneOrderedCatalogWithClosedProviderSchemas() {
        val catalog = PhoneMindToolbox.SPECS
        assertSame(MindToolCatalog.SPECS, catalog)
        val names = catalog.map { it.name }
        assertEquals(51, names.size)
        assertEquals(names.size, names.toSet().size)
        assertEquals(listOf("screen_read", "screen_look", "screen_find"), names.take(3))
        assertEquals(listOf("task_finish", "task_give_up"), names.takeLast(2))
        catalog.forEach { spec ->
            val json = spec.toWire()
            assertEquals("function", json.getString("type"))
            val function = json.getJSONObject("function")
            assertEquals(spec.name, function.getString("name"))
            assertFalse(function.getJSONObject("parameters").getBoolean("additionalProperties"))
        }
        val finish = catalog.single { it.name == "task_finish" }.parameters
        assertEquals(listOf("summary", "evidence"), finish.getJSONArray("required").strings())
    }

    @Test fun workspaceCanAddArgumentsButDoesNotOwnToolsOrMutateTheBase() {
        val catalog = PhoneMindToolbox.SPECS
        val before = catalog.map { it.toWire().toString() }
        val extended = WorkspaceSpecs.extend(catalog)
        assertEquals(catalog.map { it.name }, extended.map { it.name })
        assertEquals(before, catalog.map { it.toWire().toString() })
    }

    private fun JSONArray.strings() = (0 until length()).map { getString(it) }
}
