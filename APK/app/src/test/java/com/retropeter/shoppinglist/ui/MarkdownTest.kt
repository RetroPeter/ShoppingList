package com.retropeter.shoppinglist.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {

    @Test
    fun blocks() {
        val md = """
            # Privacy
            ## Who

            First line
            continues here.

            - one
            - two
              wrapped
            ### Rights
            #### deep
        """.trimIndent()
        assertEquals(
            listOf(
                MdBlock.Heading(1, "Privacy"),
                MdBlock.Heading(2, "Who"),
                MdBlock.Paragraph("First line continues here."),
                MdBlock.Bullet("one"),
                MdBlock.Bullet("two wrapped"),
                MdBlock.Heading(3, "Rights"),
                MdBlock.Heading(3, "deep"),
            ),
            parseMarkdown(md),
        )
    }

    @Test
    fun inlineBoldAndLinks() {
        assertEquals(
            listOf(
                MdSpan.Text("Contact ", false),
                MdSpan.Text("Jane", true),
                MdSpan.Text(" at ", false),
                MdSpan.Link("mail", "mailto:j@example.org", false),
                MdSpan.Text(" or ", false),
                MdSpan.Link("https://example.org/privacy", "https://example.org/privacy", false),
                MdSpan.Text(".", false),
            ),
            parseInline("Contact **Jane** at [mail](mailto:j@example.org) or https://example.org/privacy."),
        )
    }

    @Test
    fun unsupportedLinkSchemeStaysText() {
        assertEquals(
            listOf(MdSpan.Text("[x](javascript:alert(1))", false)),
            parseInline("[x](javascript:alert(1))"),
        )
    }
}
