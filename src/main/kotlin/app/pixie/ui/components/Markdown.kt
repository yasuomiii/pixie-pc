package app.pixie.ui.components

import android.content.ClipData
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pixie.ui.theme.AccentPalette
import app.pixie.ui.theme.Pixie
import app.pixie.ui.theme.Radii
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface MdBlock {
    data class Para(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Code(val lang: String, val code: String, val closed: Boolean) : MdBlock
    data class ListBlock(val items: List<String>, val ordered: Boolean, val start: Int) : MdBlock
    data class Quote(val text: String) : MdBlock
    data object Rule : MdBlock
}

object Markdown {
    private val headingRe = Regex("^(#{1,4})\\s+(.*)$")
    private val bulletRe = Regex("^\\s*[-*•]\\s+(.*)$")
    private val orderedRe = Regex("^\\s*(\\d{1,3})[.)]\\s+(.*)$")
    private val ruleRe = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")

    fun parse(src: String): List<MdBlock> {
        val out = ArrayList<MdBlock>()
        val lines = src.replace("\r\n", "\n").split("\n")
        var i = 0
        val para = StringBuilder()
        fun flush() {
            if (para.isNotEmpty()) { out += MdBlock.Para(para.toString().trimEnd()); para.clear() }
        }
        while (i < lines.size) {
            val line = lines[i]
            val t = line.trim()
            when {
                t.startsWith("```") -> {
                    flush()
                    val lang = t.removePrefix("```").trim()
                    val code = StringBuilder()
                    i++
                    var closed = false
                    while (i < lines.size) {
                        if (lines[i].trim().startsWith("```")) { closed = true; break }
                        if (code.isNotEmpty()) code.append('\n')
                        code.append(lines[i])
                        i++
                    }
                    out += MdBlock.Code(lang, code.toString(), closed)
                }
                t.isEmpty() -> flush()
                ruleRe.matches(line) -> { flush(); out += MdBlock.Rule }
                headingRe.matches(t) -> {
                    flush()
                    val m = headingRe.matchEntire(t)!!
                    out += MdBlock.Heading(m.groupValues[1].length, m.groupValues[2])
                }
                bulletRe.matches(line) || orderedRe.matches(line) -> {
                    flush()
                    val ordered = orderedRe.matches(line)
                    val start = if (ordered) orderedRe.matchEntire(line)!!.groupValues[1].toInt() else 1
                    val items = ArrayList<String>()
                    while (i < lines.size) {
                        val l = lines[i]
                        val m = if (ordered) orderedRe.matchEntire(l)?.groupValues?.get(2) else bulletRe.matchEntire(l)?.groupValues?.get(1)
                        if (m != null) items += m
                        else if (l.isNotBlank() && l.startsWith("  ") && items.isNotEmpty()) items[items.lastIndex] = items.last() + " " + l.trim()
                        else break
                        i++
                    }
                    i--
                    out += MdBlock.ListBlock(items, ordered, start)
                }
                t.startsWith(">") -> {
                    flush()
                    val q = StringBuilder()
                    while (i < lines.size && lines[i].trim().startsWith(">")) {
                        if (q.isNotEmpty()) q.append('\n')
                        q.append(lines[i].trim().removePrefix(">").trim())
                        i++
                    }
                    i--
                    out += MdBlock.Quote(q.toString())
                }
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(line.trimEnd()) }
            }
            i++
        }
        flush()
        return out
    }

    /** Inline-Formatierung: **fett**, *kursiv*, `code`, [Text](Link) und nackte Links. */
    fun inline(src: String, colors: InlineColors): AnnotatedString = buildAnnotatedString { appendInline(src, colors) }

    class InlineColors(val code: Color, val codeBg: Color, val link: Color)

    private val urlRe = Regex("https?://[^\\s)\\]>]+")

    private fun AnnotatedString.Builder.appendInline(s: String, k: InlineColors) {
        var i = 0
        val plain = StringBuilder()
        fun flushPlain() {
            if (plain.isEmpty()) return
            val text = plain.toString()
            plain.clear()
            var last = 0
            for (m in urlRe.findAll(text)) {
                append(text.substring(last, m.range.first))
                val url = m.value.trimEnd('.', ',', ';', ':', '!', '?')
                withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = k.link, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)))) { append(url) }
                append(m.value.removePrefix(url))
                last = m.range.last + 1
            }
            append(text.substring(last))
        }
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length && s[i + 1] in "*_`[]()#\\") { plain.append(s[i + 1]); i += 2; continue }
            if (ch == '`') {
                val end = s.indexOf('`', i + 1)
                if (end > i) {
                    flushPlain()
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = k.code, background = k.codeBg)) { append(s.substring(i + 1, end)) }
                    i = end + 1; continue
                }
            }
            if (s.startsWith("**", i) || s.startsWith("__", i)) {
                val mark = s.substring(i, i + 2)
                val end = s.indexOf(mark, i + 2)
                if (end > i + 2) {
                    flushPlain()
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { appendInline(s.substring(i + 2, end), k) }
                    i = end + 2; continue
                }
            }
            if ((ch == '*' || ch == '_') && i + 1 < s.length && !s[i + 1].isWhitespace()) {
                val end = s.indexOf(ch, i + 1)
                val boundaryOk = ch == '*' || i == 0 || !s[i - 1].isLetterOrDigit()
                if (end > i + 1 && !s[end - 1].isWhitespace() && boundaryOk) {
                    flushPlain()
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { appendInline(s.substring(i + 1, end), k) }
                    i = end + 1; continue
                }
            }
            if (ch == '[') {
                val close = s.indexOf(']', i + 1)
                if (close > i && close + 1 < s.length && s[close + 1] == '(') {
                    val endUrl = s.indexOf(')', close + 2)
                    if (endUrl > close) {
                        flushPlain()
                        val url = s.substring(close + 2, endUrl)
                        withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = k.link, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)))) {
                            append(s.substring(i + 1, close))
                        }
                        i = endUrl + 1; continue
                    }
                }
            }
            plain.append(ch); i++
        }
        flushPlain()
    }
}

/** Zeigt geparstes Markdown. [tailFade] blendet die letzten Zeichen weich ein (für das Streaming). */
@Composable
fun MarkdownBlocks(blocks: List<MdBlock>, accent: AccentPalette, modifier: Modifier = Modifier, tailFade: Int = 0) {
    val c = Pixie.colors
    val inlineColors = remember(c, accent) { Markdown.InlineColors(code = c.text, codeBg = c.surface3.copy(alpha = 0.7f), link = accent.a) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        blocks.forEachIndexed { index, b ->
            val last = index == blocks.lastIndex
            when (b) {
                is MdBlock.Para -> FadeText(b.text, Pixie.type.body, inlineColors, c.text, if (last) tailFade else 0)
                is MdBlock.Heading -> {
                    val st = when (b.level) { 1 -> Pixie.type.title2; 2 -> Pixie.type.headline.copy(fontSize = 19.sp, lineHeight = 25.sp); else -> Pixie.type.bodyStrong }
                    FadeText(b.text, st, inlineColors, c.text, if (last) tailFade else 0, Modifier.padding(top = 4.dp))
                }
                is MdBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    b.items.forEachIndexed { n, item ->
                        Row {
                            PText(if (b.ordered) "${b.start + n}." else "•", Pixie.type.body.copy(fontFeatureSettings = "tnum"), Modifier.width(26.dp), color = c.textSecondary, maxLines = 1)
                            FadeText(item, Pixie.type.body, inlineColors, c.text, if (last && n == b.items.lastIndex) tailFade else 0, Modifier.weight(1f))
                        }
                    }
                }
                is MdBlock.Quote -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(accent.a.copy(alpha = 0.6f), RoundedCornerShape(2.dp)))
                    FadeText(b.text, Pixie.type.body, inlineColors, c.textSecondary, if (last) tailFade else 0, Modifier.padding(start = 12.dp).weight(1f))
                }
                is MdBlock.Code -> CodeBlock(b.lang, b.code, accent)
                MdBlock.Rule -> Hairline(Modifier.padding(vertical = 6.dp))
            }
        }
    }
}


@Composable
private fun FadeText(
    text: String, style: TextStyle, colors: Markdown.InlineColors, color: Color, tailFade: Int, modifier: Modifier = Modifier,
) {
    val annotated = remember(text, colors, tailFade, color) {
        val base = Markdown.inline(text, colors)
        if (tailFade <= 0 || base.length == 0) base else {
            val n = minOf(tailFade, base.length)
            buildAnnotatedString {
                append(base)
                for (k in 0 until n) {
                    val idx = base.length - n + k
                    val a = 0.25f + 0.75f * (k.toFloat() / n)
                    addStyle(SpanStyle(color = color.copy(alpha = a)), idx, idx + 1)
                }
            }
        }
    }
    Text(annotated, modifier, style = style.copy(color = color))
}

@Composable
fun CodeBlock(lang: String, code: String, accent: AccentPalette, modifier: Modifier = Modifier) {
    val c = Pixie.colors
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val haptics = Pixie.haptics
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1600); copied = false } }
    val shape = RoundedCornerShape(Radii.md)
    Column(modifier.fillMaxWidth().clip(shape).background(c.surface2, shape).hairBorder(c.line, shape)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            PText(lang.ifBlank { "code" }.uppercase(), Pixie.type.caption2, Modifier.weight(1f), color = c.textTertiary, maxLines = 1)
            Row(
                Modifier.pressable(haptic = false, onClick = {
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Code", code))) }
                    haptics.confirm(); copied = true
                }).padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AnimatedContent(copied, transitionSpec = { fadeIn(Pixie.motion.fade()) togetherWith fadeOut(Pixie.motion.fade()) }, label = "copy") { done ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PIconView(if (done) PIcon.Check else PIcon.Copy, if (done) c.success else c.textSecondary, size = 16.dp)
                        PText(if (done) "Kopiert" else "Kopieren", Pixie.type.caption, color = if (done) c.success else c.textSecondary, maxLines = 1)
                    }
                }
            }
        }
        Hairline()
        Text(
            code, Modifier.horizontalScroll(rememberScrollState()).padding(14.dp),
            style = Pixie.type.mono.copy(color = c.text), softWrap = false,
        )
    }
}

@Composable
fun MarkdownText(text: String, accent: AccentPalette, modifier: Modifier = Modifier) {
    val blocks = remember(text) { Markdown.parse(text) }
    MarkdownBlocks(blocks, accent, modifier)
}
