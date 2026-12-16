package app.enduring

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp

@Composable
internal fun ExcerptCitation(
    markdown: String,
    modifier: Modifier = Modifier,
    backdropText: Color? = null,
) {
    val palette = MaterialTheme.colorScheme
    val linkColor = backdropText ?: palette.primary
    val citation = remember(markdown, linkColor) {
        val linkStyles = TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
        buildAnnotatedString {
            citationParts(markdown).forEach { part ->
                val style = when (part.format) {
                    CitationFormat.Plain -> SpanStyle()
                    CitationFormat.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
                    CitationFormat.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
                    CitationFormat.BoldItalic -> SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
                    CitationFormat.Code -> SpanStyle(fontFamily = FontFamily.Monospace)
                }
                withStyle(style) {
                    val url = part.url
                    if (url == null) append(part.text)
                    else withLink(LinkAnnotation.Url(url, linkStyles)) { append(part.text) }
                }
            }
        }
    }
    SelectionContainer {
        Text(
            citation, modifier,
            color = backdropText ?: palette.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
            textAlign = TextAlign.Right,
        )
    }
}
