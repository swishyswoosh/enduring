package app.enduring

import org.junit.Assert.assertEquals
import org.junit.Test

class CitationMarkdownTest {
    @Test fun rendersCommonCitationFormattingAndAbsoluteWebLinks() {
        val parts = citationParts("**Collected Poems**, *Volume One*. [Read online](https://example.org/book#p25)")
        assertEquals("Collected Poems, Volume One. Read online", parts.joinToString("") { it.text })
        assertEquals(CitationFormat.Bold, parts.single { it.text == "Collected Poems" }.format)
        assertEquals(CitationFormat.Italic, parts.single { it.text == "Volume One" }.format)
        assertEquals("https://example.org/book#p25", parts.single { it.text == "Read online" }.url)
    }

    @Test fun treatsUnsafeLinksAndHtmlAsText() {
        val parts = citationParts(
            "[script](javascript:alert) [relative](/page) <img src=https://example.org/pixel> [valid](http://example.org/book_(volume))",
        )
        assertEquals(listOf("http://example.org/book_(volume)"), parts.mapNotNull { it.url })
        assertEquals(
            "script relative <img src=https://example.org/pixel> valid",
            parts.joinToString("") { it.text },
        )
    }

    @Test fun supportsAutolinksCodeAndEscapedPunctuation() {
        val parts = citationParts("""\*Title\* · `**literal**` · <https://example.org/book>""")
        assertEquals("*Title* · **literal** · https://example.org/book", parts.joinToString("") { it.text })
        assertEquals(CitationFormat.Code, parts.single { it.text == "**literal**" }.format)
        assertEquals(listOf("https://example.org/book"), parts.mapNotNull { it.url })
    }
    @Test fun rendersFormattedLinksWithAnOptionalTitle() {
        val parts = citationParts("""[*Selected Poems*](https://example.org/book "Digital edition")""")
        assertEquals("Selected Poems", parts.joinToString("") { it.text })
        assertEquals(CitationFormat.Italic, parts.single().format)
        assertEquals("https://example.org/book", parts.single().url)
    }

}
