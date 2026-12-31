package com.kernova.convert

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class InteractionTest {
    private val a = Output(0, "a", "image/png", 1, displayName = "同名.png")
    private val b = a.copy(index = 1, storageKey = "b")
    private val src = Source("sample", "file", 480, 640)

    @Test fun removingOneKeepsFailuresAndOrder() {
        val before = ResultSet(listOf(a, b), listOf(Issue(2, "failed")))
        val after = before.without("a")
        assertEquals(listOf(b), after.outputs)
        assertEquals(setOf(0), after.excluded)
        assertEquals(before.errors, after.errors)
        assertSame(after, after.without("a"))
        assertEquals(setOf(0, 1), after.without("b").excluded)
        assertEquals(listOf(a, b), before.outputs)
        assertEquals(after, Json.decodeFromString(ResultSet.serializer(),
            Json.encodeToString(ResultSet.serializer(), after)))
    }

    @Test fun sameNameAndTimestampDoNotMergeHistory() {
        val one = Receipt(1L, "图片", listOf(a, b))
        val two = Receipt(1L, "图片", listOf(a))
        val both = listOf(one, two)
        assertEquals(listOf(one.copy(outputs = listOf(b)), two), both.without(one.id, "a"))
        assertEquals(listOf(two), both.without(one.id, "b").without(one.id, "a"))
        assertEquals(listOf(one), both.without(two.id, null))
        assertEquals(both, both.without("missing", "a"))
    }

    @Test fun oldHistoryAndResultsRemainReadable() {
        val row = """{"time":1,"label":"图片","outputs":[{"index":0,"name":"x","mime":"image/png","bytes":1}]}"""
        val receipt = Json.decodeFromString(Receipt.serializer(), row)
        assertEquals("", receipt.grant)
        assertEquals("x", receipt.outputs.single().storageKey)
        assertNotEquals(receipt.id, Json.decodeFromString(Receipt.serializer(), row).id)
        assertTrue(Json.decodeFromString(ResultSet.serializer(), "{}").excluded.isEmpty())
    }

    @Test fun onlyWarnAboutSelectedPages() {
        val doc = Draft(Tool.EDIT, listOf(src, src.copy(crop = Crop(l = .2f))), Options(target = "PDF"))
        assertTrue(doc.exportNotices().single().contains("遮密"))
        assertTrue(doc.copy(options = doc.options.copy(range = "1")).exportNotices().isEmpty())
        assertTrue(doc.copy(options = doc.options.copy(target = "TXT")).exportNotices().single().contains("整页"))
        assertTrue(doc.copy(options = doc.options.copy(target = "PNG")).exportNotices().isEmpty())
    }

    @Test fun colourAndAudioLossDependOnActualSource() {
        assertTrue(Draft(Tool.IMAGE, listOf(src)).exportNotices().isEmpty())
        assertEquals(2, Draft(Tool.PDF, listOf(src.copy(wide = true, animated = true))).exportNotices().size)
        val film = Draft(Tool.MEDIA, listOf(src.copy(kind = Kind.VIDEO, audio = true)))
        fun notices(target: String, mute: Boolean = false) =
            film.copy(options = Options(target = target, mute = mute)).exportNotices()
        assertTrue(notices("MP4").isEmpty())
        assertTrue(notices("GIF").single().contains("音轨"))
        assertTrue(notices("MP4", true).single().contains("音轨"))
        assertTrue(notices("MP3").single().contains("画面"))
    }

    @Test fun restoredJsonErrorsDoNotDisplayDocumentContents() {
        val draft = Draft(Tool.DOCUMENT, listOf(src.copy(container = "json")))
        val old = ResultSet(errors = listOf(Issue(0, "Value {private} cannot be converted to JSONArray")))
        val cleaned = old.cleanRestoredIssues(draft)
        assertEquals(JSON_TABLE_HINT, cleaned.errors.single().message)
        assertEquals(cleaned, cleaned.cleanRestoredIssues(draft))
        assertEquals(old, old.cleanRestoredIssues(draft.copy(tool = Tool.IMAGE)))
    }
}
