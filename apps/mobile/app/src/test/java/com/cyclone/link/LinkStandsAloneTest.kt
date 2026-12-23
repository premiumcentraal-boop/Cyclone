package com.cyclone.link

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Other apps copy this folder as it is (scripts/link/export.py), so it may use nothing of Cyclone's. */
class LinkStandsAloneTest {
    @Test
    fun itUsesOnlyJavaAndroidAndItself() {
        val folder = listOf(File("src/main/java/com/cyclone/link"), File("app/src/main/java/com/cyclone/link")).first { it.isDirectory }
        val files = folder.walk().filter { it.isFile }.toList()
        assertEquals("only Java, so an app without Kotlin can build it", emptyList<File>(), files.filter { it.extension != "java" })
        val allowed = Regex("^import (static )?(java|javax\\.crypto|org\\.json|com\\.cyclone\\.link)\\..*")
        for (file in files) {
            val onPhone = file.parentFile.name == "android"
            val strange = file.readLines().filter { it.startsWith("import ") && !allowed.matches(it) && !(onPhone && it.startsWith("import android.")) }
            assertEquals(file.name, emptyList<String>(), strange)
            assertEquals(file.name, false, file.readText().contains("com.cyclone.mobile"))
        }
    }
}
