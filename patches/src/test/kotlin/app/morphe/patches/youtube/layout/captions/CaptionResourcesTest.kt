package app.morphe.patches.youtube.layout.captions

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CaptionResourcesTest {
    @Test
    fun `caption strings remain standalone resources`() {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(
            File("src/main/resources/addresources/values/youtube/strings.xml"))
        val strings = document.getElementsByTagName("string")
        val required = setOf("morphe_get_caption_cookies_loading", "morphe_export_transcript_title",
            "morphe_export_transcript_saved", "morphe_export_transcript_error")
        val found = mutableSetOf<String>()
        for (i in 0 until strings.length) {
            val node = strings.item(i)
            assertEquals("resources", node.parentNode.nodeName, "Nested string: ${node.attributes.getNamedItem("name")}")
            val name = node.attributes.getNamedItem("name").nodeValue
            assertTrue(found.add(name), "Duplicate string: $name")
        }
        assertTrue(found.containsAll(required))
    }

    @Test
    fun `account diagnostics never interpolate the PageID`() {
        val source = File("../extensions/shared-youtube/library/src/main/java/app/morphe/extension/shared/innertube/utils/AuthUtils.java").readText()
        assertFalse(source.lineSequence().filter { it.contains("Logger.") }
            .any { it.contains("newlyPageIDHeaderValue") || it.contains("+ pageId") })
    }
}
