package com.freedomfighter.readersrecorder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class RecordingTest {
    @Test fun legacyUntitledKeepsOldKindInBase() {
        val r = Recording(id = "abcd-1234", title = "auto", createdAt = 1_760_000_000_000L, durationMs = 5_000L, kind = "conversation")
        assertTrue(r.base.endsWith("_conversation"))
    }

    @Test fun newUntitledRecordingsInSameMinuteDoNotCollide() {
        val a = Recording(id = "a1b2-0000", title = "auto", createdAt = 1_760_000_000_000L, durationMs = 5_000L)
        val b = Recording(id = "c3d4-0000", title = "auto", createdAt = 1_760_000_000_000L, durationMs = 5_000L)
        assertTrue(a.base.endsWith("_a1b2"))
        assertTrue(b.base.endsWith("_c3d4"))
        assertNotEquals(a.base, b.base)
    }

    @Test fun namedOrImportedUsesSanitisedTitle() {
        val r = Recording(id = "a1b2-0000", title = "Entretien : Jean / Marie?", createdAt = 1_760_000_000_000L, durationMs = 5_000L, named = true, ext = "mp3")
        assertTrue(r.base.endsWith("_Entretien Jean Marie"))
        assertEquals("mp3", r.ext)
    }

    @Test fun safeFileNameStripsForbiddenCharacters() {
        assertEquals("Note 12 03", Recording.safeFileName("  Note: 12/03?  "))
        assertEquals("recording", Recording.safeFileName(" / : * ? "))
    }

    @Test fun allSixLocalesHaveCompleteStringParity() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        fun keys(dir: String): Set<String> {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$dir/strings.xml"))
            val nodes = doc.getElementsByTagName("string")
            return (0 until nodes.length).map { nodes.item(it).attributes.getNamedItem("name").nodeValue }.toSet()
        }
        val untranslated = setOf("app_name", "widget_name")
        val expected = keys("values") - untranslated
        for (locale in listOf("values-fr", "values-de", "values-es", "values-pt", "values-ru")) {
            assertEquals("Mismatch in $locale", expected, keys(locale) - untranslated)
        }
    }
}
