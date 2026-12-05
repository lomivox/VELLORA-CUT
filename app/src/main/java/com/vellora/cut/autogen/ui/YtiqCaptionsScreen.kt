package com.vellora.cut.autogen.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vellora.cut.autogen.network.CaptionResult
import com.vellora.cut.autogen.network.CaptionTrack
import com.vellora.cut.autogen.network.YouTubeTranscript
import kotlinx.coroutines.launch

/** Longest caption list the translator will work through in one go (40 lines per AI request). */
private const val MAX_TRANSLATE_LINES = 400

/**
 * Paste any public YouTube link (your own video or a competitor's) and read what is said in it, with timestamps.
 * The first seconds are shown separately as the "hook", and the AI can explain why it works and what to learn from it.
 */
@Composable
fun YtiqCaptionsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var track by remember { mutableStateOf<CaptionTrack?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showTimes by remember { mutableStateOf(true) }
    var aiBusy by remember { mutableStateOf(false) }
    var aiText by remember { mutableStateOf<String?>(null) }
    var transLang by remember { mutableStateOf<String?>(null) }
    var transBusy by remember { mutableStateOf(false) }
    var transCancel by remember { mutableStateOf(false) }
    var transNote by remember { mutableStateOf<String?>(null) }
    var transLines by remember { mutableStateOf<List<String>?>(null) }

    fun pasteFromClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        if (!text.isNullOrBlank()) link = text.trim()
    }

    fun copy(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
    }

    fun load() {
        if (busy) return
        val id = YouTubeTranscript.videoIdFrom(link)
        if (id == null) {
            error = "This does not look like a YouTube video link"
            return
        }
        scope.launch {
            busy = true
            error = null
            track = null
            aiText = null
            transLines = null
            transNote = null
            when (val r = YouTubeTranscript.load(id)) {
                is CaptionResult.Ok -> track = r.track
                is CaptionResult.NoCaptions -> error = "This video has no captions, so there is nothing to read"
                is CaptionResult.Failed -> error = r.message
            }
            busy = false
        }
    }

    fun translate(t: CaptionTrack, lang: String) {
        if (transBusy) return
        scope.launch {
            transBusy = true
            transCancel = false
            transLang = lang
            transLines = null
            transNote = null
            val langDesc = when (lang) {
                "Urdu" -> "natural Urdu written in Urdu script"
                "Roman Urdu" -> "Roman Urdu (Urdu written with English letters)"
                "Hindi" -> "natural Hindi written in Devanagari script"
                else -> "natural English"
            }
            val chunks = t.lines.take(MAX_TRANSLATE_LINES).chunked(40)
            val out = ArrayList<String>()
            var failedMsg: String? = null
            for ((ci, chunk) in chunks.withIndex()) {
                if (transCancel) break
                transNote = "Translating to $lang… part ${ci + 1}/${chunks.size}"
                val numbered = chunk.mapIndexed { i, l -> "${i + 1}|${l.text}" }.joinToString("\n")
                val prompt = "You are a careful translator. Translate each numbered line below into $langDesc.\n" +
                    "Rules:\n" +
                    "- Keep the numbering exactly: answer with one line per input line, written as N|translation, and nothing else.\n" +
                    "- Translate the meaning faithfully. Do not add, remove or explain anything.\n" +
                    "- The lines are captions of speech and may contain speech-recognition mistakes: fix an obvious mistake only when the meaning is clear.\n" +
                    "- Names stay recognisable, written naturally in the target language. This is a pure translation task.\n\n" +
                    "LINES:\n" + numbered
                when (val ai = YtiqAi.text(context, prompt)) {
                    is YtiqAiResult.Ok -> {
                        val map = HashMap<Int, String>()
                        for (line in ai.text.lines()) {
                            val m = Regex("^\\s*(\\d+)\\s*[|:]\\s*(.*)$").find(line) ?: continue
                            map[m.groupValues[1].toInt()] = m.groupValues[2].trim()
                        }
                        chunk.forEachIndexed { i, l -> out.add(map[i + 1]?.takeIf { it.isNotBlank() } ?: l.text) }
                    }
                    is YtiqAiResult.Fail -> {
                        failedMsg = ai.message
                    }
                }
                if (failedMsg != null) break
            }
            transLines = if (out.isEmpty()) null else out.toList()
            transNote = when {
                failedMsg != null -> "⚠ $failedMsg" + (if (out.isNotEmpty()) " — the rest was not translated" else "")
                transCancel -> "Stopped — only the first ${out.size} lines are translated"
                t.lines.size > MAX_TRANSLATE_LINES -> "Only the first $MAX_TRANSLATE_LINES lines were translated"
                else -> null
            }
            transBusy = false
        }
    }

    fun analyse(t: CaptionTrack) {
        if (aiBusy) return
        scope.launch {
            aiBusy = true
            aiText = null
            val prompt = "Below is what is said in a YouTube video (captions" +
                (if (t.auto) ", made by YouTube's speech-to-text, so it can contain mistakes and may be written in a different script" else "") +
                "). Study it for a creator who wants to learn from it. Answer in these parts, short and concrete:\n" +
                "1) HOOK: quote or describe how the first 15 seconds start, and why it keeps people watching.\n" +
                "2) STRUCTURE: the main parts of the video in order.\n" +
                "3) WHAT TO LEARN: 3 things to copy in the style (never the content).\n" +
                "4) IDEAS: 3 new video ideas with clickable titles for my own channel, on a related topic, that are NOT copies of this video.\n" +
                "Do not invent anything that is not in the text.\n\nCAPTIONS:\n" + t.timed().take(6000)
            when (val ai = YtiqAi.text(context, prompt, useLanguage = true)) {
                is YtiqAiResult.Ok -> aiText = ai.text.trim()
                is YtiqAiResult.Fail -> aiText = "⚠ ${ai.message}"
            }
            aiBusy = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(YtBg)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(text = "Captions from a link", color = YtText, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            text = "Paste any public YouTube video link — yours or a competitor's — to read what is said in it.",
            color = YtMuted,
            fontSize = 14.sp
        )

        BasicTextField(
            value = link,
            onValueChange = { link = it },
            singleLine = true,
            textStyle = TextStyle(color = YtText, fontSize = 15.sp),
            cursorBrush = SolidColor(YtAccent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { load() }),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(YtCard)
                        .padding(horizontal = 16.dp, vertical = 13.dp)
                ) {
                    if (link.isEmpty()) Text(text = "https://youtu.be/…", color = YtMuted, fontSize = 15.sp)
                    inner()
                }
            }
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            CpButton("📋 Paste", primary = false, modifier = Modifier.weight(1f)) { pasteFromClipboard() }
            CpButton(
                if (busy) "Reading…" else "Get captions",
                primary = true,
                enabled = !busy && link.isNotBlank(),
                modifier = Modifier.weight(1.4f)
            ) { load() }
        }

        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(color = YtAccent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                Text(text = "Reading the captions…", color = YtMuted, fontSize = 14.sp)
            }
        }

        error?.let {
            Surface(shape = RoundedCornerShape(14.dp), color = YtCard, modifier = Modifier.fillMaxWidth()) {
                Text(text = "⚠ $it", color = Color(0xFFFF6B6B), fontSize = 14.sp, modifier = Modifier.padding(14.dp))
            }
        }

        track?.let { t ->
            val kind = if (t.auto) "auto captions (YouTube speech-to-text, may contain mistakes)" else "written captions"
            Text(
                text = "${t.lines.size} lines • language: ${t.language.ifBlank { "?" }} • $kind",
                color = YtMuted,
                fontSize = 13.sp
            )

            val hook = t.lines.filter { it.startSec <= 15 }.joinToString(" ") { it.text }
            if (hook.isNotBlank()) {
                Surface(shape = RoundedCornerShape(16.dp), color = YtCard, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(text = "🎣 Hook (first 15 seconds)", color = YtText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        SelectionContainer { Text(text = hook, color = YtText, fontSize = 15.sp) }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                CpButton("Copy all", primary = false, modifier = Modifier.weight(1f)) {
                    copy("captions", if (showTimes) t.timed() else t.plain())
                }
                CpButton(
                    if (showTimes) "Hide times" else "Show times",
                    primary = false,
                    modifier = Modifier.weight(1f)
                ) { showTimes = !showTimes }
            }
            CpButton(
                if (aiBusy) "AI is studying it…" else "🤖 AI: why it works + ideas for me",
                primary = true,
                enabled = !aiBusy,
                modifier = Modifier.fillMaxWidth()
            ) { analyse(t) }

            if (aiBusy) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(color = YtAccent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    Text(text = "Ruko…", color = YtMuted, fontSize = 14.sp)
                }
            }
            aiText?.let { a ->
                Surface(shape = RoundedCornerShape(16.dp), color = YtCard, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectionContainer { Text(text = a, color = YtText, fontSize = 15.sp) }
                        CpButton("Copy", primary = false, modifier = Modifier.fillMaxWidth()) { copy("ai", a) }
                    }
                }
            }

            Surface(shape = RoundedCornerShape(16.dp), color = YtCard, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(text = "🌐 Translate captions", color = YtText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        CpButton("Urdu", primary = transLang == "Urdu" && transLines != null, enabled = !transBusy, modifier = Modifier.weight(1f)) { translate(t, "Urdu") }
                        CpButton("English", primary = transLang == "English" && transLines != null, enabled = !transBusy, modifier = Modifier.weight(1f)) { translate(t, "English") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        CpButton("Roman Urdu", primary = transLang == "Roman Urdu" && transLines != null, enabled = !transBusy, modifier = Modifier.weight(1f)) { translate(t, "Roman Urdu") }
                        CpButton("Hindi", primary = transLang == "Hindi" && transLines != null, enabled = !transBusy, modifier = Modifier.weight(1f)) { translate(t, "Hindi") }
                    }
                    if (transBusy) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(color = YtAccent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                            Text(text = transNote ?: "Translating…", color = YtMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text(
                                text = "Stop",
                                color = YtText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { transCancel = true }.padding(8.dp)
                            )
                        }
                    } else {
                        transNote?.let { Text(text = it, color = YtMuted, fontSize = 13.sp) }
                    }
                    transLines?.let { tl ->
                        val shown = if (showTimes) {
                            tl.mapIndexed { i, x ->
                                val sec = t.lines[i].startSec
                                "[${sec / 60}:${"%02d".format(sec % 60)}] $x"
                            }.joinToString("\n")
                        } else {
                            tl.joinToString(" ")
                        }
                        Text(text = "Translated to ${transLang ?: ""}:", color = YtMuted, fontSize = 13.sp)
                        SelectionContainer {
                            Text(text = shown, color = YtText, fontSize = 15.sp, lineHeight = 23.sp)
                        }
                        CpButton("Copy translation", primary = false, modifier = Modifier.fillMaxWidth()) { copy("translation", shown) }
                    }
                }
            }

            Surface(shape = RoundedCornerShape(16.dp), color = YtCard, modifier = Modifier.fillMaxWidth()) {
                SelectionContainer {
                    Text(
                        text = if (showTimes) t.timed() else t.plain(),
                        color = YtText,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun CpButton(
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (primary && enabled) YtAccent else YtTrack)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (enabled) Color.White else YtMuted,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
