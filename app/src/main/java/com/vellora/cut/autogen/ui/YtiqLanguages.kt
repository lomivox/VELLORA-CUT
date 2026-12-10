package com.vellora.cut.autogen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vellora.cut.autogen.network.ManagedVideo
import com.vellora.cut.autogen.network.YouTubeVideoManager
import com.vellora.cut.autogen.network.YouTubeVideoManager.VideoLocalization
import com.vellora.cut.autogen.network.YtResult
import kotlinx.coroutines.launch

private val LANGUAGES = listOf("en" to "English", "ur" to "Urdu", "hi" to "Hindi", "ar" to "Arabic")

private fun baseOf(code: String) = code.substringBefore('-').lowercase()

private fun nameOf(code: String) = LANGUAGES.firstOrNull { it.first == baseOf(code) }?.second ?: code

private fun guessLanguage(video: ManagedVideo): String =
    video.defaultLanguage?.takeIf { it.isNotBlank() } ?: if (video.title.any { it in '\u0600'..'\u06FF' }) "ur" else "en"

/**
 * One video, several languages: the AI translates the title and description, and YouTube shows each viewer the version
 * in their own language. Uses YouTube's "localizations", so it is the same video, not a copy.
 */
@Composable
fun YtiqLanguagesSection(video: ManagedVideo, tokenProvider: suspend () -> String?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var original by remember(video.id) { mutableStateOf(guessLanguage(video)) }
    val targets = remember(video.id) { mutableStateListOf<String>() }
    val drafts = remember(video.id) { mutableStateMapOf<String, VideoLocalization>() }
    var saved by remember(video.id) { mutableStateOf<Map<String, VideoLocalization>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(video.id) {
        val token = tokenProvider() ?: return@LaunchedEffect
        when (val r = YouTubeVideoManager.getLocalizations(token, video.id)) {
            is YtResult.Ok -> saved = r.value
            is YtResult.Fail -> {}
        }
    }

    fun translate() {
        if (busy || targets.isEmpty()) return
        scope.launch {
            busy = true
            for (code in targets.toList()) {
                val name = nameOf(code)
                message = "Translating to $name…"
                val prompt = "Translate this YouTube video's title and description into $name. Keep the meaning, make it natural " +
                    "and good for search for $name-speaking viewers. The title must be under 100 characters. Do not add any new " +
                    "claim or story. Keep hashtags and links as they are.\n\nTitle: ${video.title}\n\nDescription:\n" +
                    "${video.description.take(2500)}\n\nAnswer in exactly this format and nothing else:\nTITLE: <title>\nDESCRIPTION: <description>"
                when (val ai = YtiqAi.text(context, prompt)) {
                    is YtiqAiResult.Fail -> {
                        message = "⚠ ${ai.message}"
                        busy = false
                        return@launch
                    }
                    is YtiqAiResult.Ok -> {
                        val m = Regex("(?is)TITLE:\\s*(.*?)\\s*DESCRIPTION:\\s*(.*)").find(ai.text)
                        if (m == null) {
                            message = "⚠ Could not understand the AI's answer for $name"
                            busy = false
                            return@launch
                        }
                        drafts[code] = VideoLocalization(m.groupValues[1].trim().take(100), m.groupValues[2].trim())
                    }
                }
            }
            message = "Review the translations, then save."
            busy = false
        }
    }

    fun save() {
        if (busy || drafts.isEmpty()) return
        for ((code, l) in drafts) {
            val problem = YouTubeVideoManager.validate(l.title.trim(), l.description, emptyList())
            if (problem != null) {
                message = "⚠ ${nameOf(code)}: $problem"
                return
            }
        }
        scope.launch {
            busy = true
            message = "Saving…"
            val token = tokenProvider()
            if (token == null) {
                message = "⚠ Login missing — reconnect the channel in Settings"
                busy = false
                return@launch
            }
            val merged = LinkedHashMap<String, VideoLocalization>(saved)
            for ((code, l) in drafts) merged[code] = VideoLocalization(l.title.trim(), l.description)
            merged.keys.removeAll { baseOf(it) == baseOf(original) }
            when (val r = YouTubeVideoManager.saveLocalizations(token, video, original, merged)) {
                is YtResult.Ok -> {
                    saved = merged
                    drafts.clear()
                    message = "✅ Saved: " + merged.keys.joinToString(", ") { nameOf(it) }
                }
                is YtResult.Fail -> message = "⚠ ${r.message}"
            }
            busy = false
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = YtText, unfocusedTextColor = YtText, focusedBorderColor = YtAccent, unfocusedBorderColor = YtMuted
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(YtCard)
            .padding(14.dp)
    ) {
        Text(text = "🌐 Languages", color = YtText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(text = "Viewers see the title and description in their own language.", color = YtMuted, fontSize = 11.sp)

        Spacer(modifier = Modifier.height(10.dp))
        Text(text = "Original language of this video", color = YtMuted, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(6.dp))
        LanguageChips(LANGUAGES, setOf(baseOf(original))) { code ->
            original = code
            targets.removeAll { baseOf(it) == baseOf(code) }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(text = "Add translations", color = YtMuted, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(6.dp))
        LanguageChips(LANGUAGES.filter { it.first != baseOf(original) }, targets.toSet()) { code ->
            if (code in targets) targets.remove(code) else targets.add(code)
        }
        if (saved.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = "On YouTube now: " + saved.keys.joinToString(", ") { nameOf(it) }, color = YtMuted, fontSize = 11.sp)
        }

        Spacer(modifier = Modifier.height(10.dp))
        Button(
            onClick = { translate() },
            enabled = !busy && targets.isNotEmpty(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = YtAccent)
        ) { Text(text = "✨ Translate with AI", color = YtText, fontSize = 13.sp) }

        for (code in targets) {
            val d = drafts[code] ?: continue
            Spacer(modifier = Modifier.height(10.dp))
            Text(text = nameOf(code), color = YtText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = d.title,
                onValueChange = { drafts[code] = d.copy(title = it.take(100)) },
                label = { Text("Title (${d.title.length}/100)") },
                modifier = Modifier.fillMaxWidth(), enabled = !busy, colors = fieldColors
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = d.description,
                onValueChange = { drafts[code] = d.copy(description = it) },
                label = { Text("Description") },
                minLines = 2, maxLines = 6,
                modifier = Modifier.fillMaxWidth(), enabled = !busy, colors = fieldColors
            )
        }

        if (drafts.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = { save() },
                enabled = !busy,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = YtAccent)
            ) { Text(text = "💾 Save languages to YouTube", color = YtText, fontSize = 13.sp) }
        }
        message?.let {
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = it, color = YtText, fontSize = 12.sp)
        }
    }
}

@Composable
private fun LanguageChips(options: List<Pair<String, String>>, selected: Set<String>, onClick: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (code, name) ->
            val isSelected = code in selected
            Text(
                text = name,
                color = YtText,
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (isSelected) YtAccent else YtBg)
                    .clickable { onClick(code) }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            )
        }
    }
}
