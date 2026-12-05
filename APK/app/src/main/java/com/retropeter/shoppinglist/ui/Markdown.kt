package com.retropeter.shoppinglist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

// Tiny markdown renderer for the privacy notice - no library. Supports
// headings #..###, paragraphs, "-" lists, **bold**, [text](url) and bare
// https:// links. Everything else is shown as plain text.

internal sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Bullet(val text: String) : MdBlock
}

internal sealed interface MdSpan {
    data class Text(val text: String, val bold: Boolean) : MdSpan
    data class Link(val text: String, val url: String, val bold: Boolean) : MdSpan
}

private val headingRegex = Regex("^(#{1,6})\\s+(.*)$")
private val bulletRegex = Regex("^\\s*[-*]\\s+(.*)$")

internal fun parseMarkdown(source: String): List<MdBlock> {
    val blocks = mutableListOf<MdBlock>()
    val paragraph = StringBuilder()
    var bullet: StringBuilder? = null

    fun flush() {
        if (paragraph.isNotEmpty()) blocks += MdBlock.Paragraph(paragraph.toString())
        paragraph.clear()
        bullet?.let { blocks += MdBlock.Bullet(it.toString()) }
        bullet = null
    }

    for (raw in source.lines()) {
        val line = raw.trimEnd()
        val heading = headingRegex.find(line)
        val item = bulletRegex.find(line)
        when {
            line.isBlank() -> flush()
            heading != null -> {
                flush()
                val level = heading.groupValues[1].length.coerceAtMost(3)
                blocks += MdBlock.Heading(level, heading.groupValues[2].trimEnd('#', ' '))
            }
            item != null -> {
                flush()
                bullet = StringBuilder(item.groupValues[1])
            }
            // Indented line right after a list item continues it.
            bullet != null && raw.startsWith(" ") -> bullet!!.append(' ').append(line.trim())
            else -> {
                bullet?.let { blocks += MdBlock.Bullet(it.toString()) }
                bullet = null
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(line.trim())
            }
        }
    }
    flush()
    return blocks
}

private val linkSchemes = listOf("https://", "http://", "mailto:")

internal fun parseInline(text: String): List<MdSpan> {
    val spans = mutableListOf<MdSpan>()
    val buffer = StringBuilder()
    var bold = false
    var i = 0

    fun flushText() {
        if (buffer.isNotEmpty()) spans += MdSpan.Text(buffer.toString(), bold)
        buffer.clear()
    }

    while (i < text.length) {
        // **bold**
        if (text.startsWith("**", i)) {
            flushText()
            bold = !bold
            i += 2
            continue
        }
        // [label](url)
        if (text[i] == '[') {
            val close = text.indexOf("](", i + 1)
            val end = if (close > 0) text.indexOf(')', close + 2) else -1
            if (close > 0 && end > 0) {
                val url = text.substring(close + 2, end).trim()
                if (linkSchemes.any { url.startsWith(it) }) {
                    flushText()
                    spans += MdSpan.Link(text.substring(i + 1, close), url, bold)
                    i = end + 1
                    continue
                }
            }
        }
        // bare http(s):// link, not inside a word
        if ((text.startsWith("https://", i) || text.startsWith("http://", i)) &&
            (i == 0 || !text[i - 1].isLetterOrDigit())
        ) {
            var end = i
            while (end < text.length && !text[end].isWhitespace() && text[end] != ')' && text[end] != '>') end++
            // Trailing punctuation belongs to the sentence.
            while (end > i && text[end - 1] in ".,;:!?\"'") end--
            flushText()
            val url = text.substring(i, end)
            spans += MdSpan.Link(url, url, bold)
            i = end
            continue
        }
        buffer.append(text[i])
        i++
    }
    flushText()
    return spans
}

private fun inlineAnnotated(text: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    val linkStyle = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    for (span in parseInline(text)) {
        when (span) {
            is MdSpan.Text -> if (span.bold) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) }
            } else {
                append(span.text)
            }
            // LinkAnnotation.Url opens through LocalUriHandler (browser / mail app).
            is MdSpan.Link -> withLink(LinkAnnotation.Url(span.url, linkStyle)) {
                if (span.bold) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) }
                } else {
                    append(span.text)
                }
            }
        }
    }
}

@Composable
fun MarkdownText(markdown: String, modifier: Modifier = Modifier) {
    val blocks = remember(markdown) { parseMarkdown(markdown) }
    val linkColor = MaterialTheme.colorScheme.primary
    val typography = MaterialTheme.typography
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (block in blocks) {
            when (block) {
                is MdBlock.Heading -> Text(
                    inlineAnnotated(block.text, linkColor),
                    style = when (block.level) {
                        1 -> typography.headlineSmall
                        2 -> typography.titleLarge
                        else -> typography.titleMedium
                    },
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = if (block.level == 1) 0.dp else 8.dp),
                )
                is MdBlock.Paragraph -> Text(
                    inlineAnnotated(block.text, linkColor),
                    style = typography.bodyLarge,
                )
                is MdBlock.Bullet -> Row {
                    Text("•", style = typography.bodyLarge)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        inlineAnnotated(block.text, linkColor),
                        style = typography.bodyLarge,
                    )
                }
            }
        }
    }
}
