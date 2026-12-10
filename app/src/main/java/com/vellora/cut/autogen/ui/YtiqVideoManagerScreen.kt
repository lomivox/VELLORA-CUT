package com.vellora.cut.autogen.ui

import android.content.Context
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vellora.cut.autogen.network.ChannelInfo
import com.vellora.cut.autogen.network.ManagedVideo
import com.vellora.cut.autogen.network.PlaylistInfo
import com.vellora.cut.autogen.network.YouTubeAuthManager
import com.vellora.cut.autogen.network.YouTubeTranscript
import com.vellora.cut.autogen.network.YouTubeVideoManager
import com.vellora.cut.autogen.network.YtResult
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private fun normalize(s: String): String = s.lowercase()

/** True when EVERY word typed matches somewhere in the video's title, description or tags. */
private fun matches(v: ManagedVideo, query: String): Boolean {
    val words = normalize(query).split(Regex("\\s+")).filter { it.isNotBlank() }
    if (words.isEmpty()) return true
    val hay = normalize(v.title + "\n" + v.description + "\n" + v.tags.joinToString(" "))
    return words.all { hay.contains(it) }
}

private fun normText(s: String): String = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

private fun fmtDuration(sec: Long): String {
    if (sec <= 0) return "—"
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s) else String.format(java.util.Locale.US, "%d:%02d", m, s)
}

private data class DuplicateGroup(val reasons: List<String>, val videos: List<ManagedVideo>)

/** True when two lengths are close enough for a re-upload (a few seconds, or 10% for long videos). */
private fun durClose(a: Long, b: Long): Boolean = Math.abs(a - b) <= maxOf(5L, maxOf(a, b) / 10)

/** 0.0..1.0: how much of what is SAID in two videos is the same (by caption text). 0 when too little speech to judge. */
private fun spokenSimilarity(a: String, b: String): Double {
    val wa = normText(a).split(' ').filter { it.isNotBlank() }
    val wb = normText(b).split(' ').filter { it.isNotBlank() }
    if (wa.size < 6 || wb.size < 6) return 0.0 // too little speech to judge (Shorts are short, so 6 words is enough)
    fun grams(w: List<String>, tri: Boolean): Set<String> =
        if (tri) (0..w.size - 3).map { w[it] + " " + w[it + 1] + " " + w[it + 2] }.toSet() else w.toSet()
    val tri = wa.size >= 12 && wb.size >= 12
    val ga = grams(wa, tri)
    val gb = grams(wb, tri)
    val inter = ga.count { it in gb }
    val union = ga.size + gb.size - inter
    val j = if (union == 0) 0.0 else inter.toDouble() / union
    // Short speech is compared word by word, which matches easier, so it must match more to count (75% here = 60% there).
    return if (tri) j else j * 0.8
}

/** Videos worth listening to: only those with another video of nearly the same length (a copy has the same length). */
private fun spokenCandidates(videos: List<ManagedVideo>): List<ManagedVideo> =
    videos.filter { v -> v.durationSec > 0 && videos.any { o -> o !== v && o.durationSec > 0 && durClose(v.durationSec, o.durationSec) } }

/**
 * Finds videos that look like repeats of each other: same title, nearly the same title, the same description,
 * and — when the title also matches — the same length (a strong hint that one video was uploaded twice).
 * YouTube gives no way to compare the pictures/sound of two videos, so the last check is always the person's own:
 * play both and decide.
 */
private fun findDuplicates(videos: List<ManagedVideo>, spoken: Map<String, String> = emptyMap()): List<DuplicateGroup> {
    val n = videos.size
    if (n < 2) return emptyList()
    val titles = videos.map { normText(it.title) }
    val descs = videos.map { normText(it.description) }
    val tokenSets = titles.map { t -> t.split(' ').filter { it.isNotBlank() }.toSet() }
    val parent = IntArray(n) { it }
    fun find(x: Int): Int {
        var r = x
        while (parent[r] != r) {
            parent[r] = parent[parent[r]]
            r = parent[r]
        }
        return r
    }
    class PairInfo(val i: Int, val reasons: Set<String>)
    val pairs = ArrayList<PairInfo>()
    for (i in 0 until n) {
        for (j in i + 1 until n) {
            val sameTitle = titles[i].isNotBlank() && titles[i] == titles[j]
            val sameDesc = descs[i].length >= 40 && descs[i] == descs[j]
            var similar = false
            if (!sameTitle && tokenSets[i].size >= 3 && tokenSets[j].size >= 3) {
                val inter = tokenSets[i].count { it in tokenSets[j] }
                val union = tokenSets[i].size + tokenSets[j].size - inter
                similar = union > 0 && inter.toDouble() / union >= 0.8
            }
            var spokenPct = 0
            val sa = spoken[videos[i].id]
            val sb = spoken[videos[j].id]
            if (sa != null && sb != null) {
                val dI = videos[i].durationSec
                val dJ = videos[j].durationSec
                if (dI <= 0 || dJ <= 0 || durClose(dI, dJ)) spokenPct = (spokenSimilarity(sa, sb) * 100).toInt()
            }
            val spokenSame = spokenPct >= 60
            if (!(sameTitle || sameDesc || similar || spokenSame)) continue
            val sameLength = videos[i].durationSec > 0 && Math.abs(videos[i].durationSec - videos[j].durationSec) <= 2 && (sameTitle || similar || spokenSame)
            val reasons = LinkedHashSet<String>()
            if (sameTitle) reasons.add("Title bilkul ek jaisa")
            if (similar) reasons.add("Title milta-julta")
            if (sameDesc) reasons.add("Same description")
            if (spokenSame) reasons.add("🎙 Awaaz/bol ek jaisa ($spokenPct%)")
            if (sameLength) reasons.add("Same length (possible re-upload)")
            val ri = find(i)
            val rj = find(j)
            if (ri != rj) parent[ri] = rj
            pairs.add(PairInfo(i, reasons))
        }
    }
    val reasonsByRoot = HashMap<Int, LinkedHashSet<String>>()
    pairs.forEach { reasonsByRoot.getOrPut(find(it.i)) { LinkedHashSet() }.addAll(it.reasons) }
    val members = HashMap<Int, MutableList<ManagedVideo>>()
    for (i in 0 until n) members.getOrPut(find(i)) { ArrayList() }.add(videos[i])
    return members.entries
        .filter { it.value.size >= 2 }
        .map { e -> DuplicateGroup(reasonsByRoot[e.key]?.toList().orEmpty(), e.value.sortedBy { it.publishedAt }) }
        .sortedByDescending { it.videos.size }
}

/**
 * "My Videos": every video of the channel in one list. Search shows all videos that match what was typed; tap a
 * video to change its title / description / tags (saved straight to YouTube) or to delete it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YtiqVideoManagerScreen(
    email: String?,
    uploadsId: String?,
    onPlay: (videoId: String, title: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var videos by remember { mutableStateOf<List<ManagedVideo>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<ManagedVideo?>(null) }
    var showDuplicates by remember { mutableStateOf(false) }
    var spoken by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var spokenBusy by remember { mutableStateOf(false) }
    var spokenInfo by remember { mutableStateOf("") }
    var spokenTried by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showTags by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showPlaylist by remember { mutableStateOf(false) }
    var confirmHashtags by remember { mutableStateOf<List<ManagedVideo>?>(null) }
    var channelInfo by remember { mutableStateOf<ChannelInfo?>(null) }
    var confirmFix by remember { mutableStateOf<FixRequest?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }
    var fixOpen by remember { mutableStateOf(false) }
    var fixRunning by remember { mutableStateOf(false) }
    var fixText by remember { mutableStateOf("") }
    var fixCancel by remember { mutableStateOf(false) }
    var backupCount by remember { mutableStateOf(TitleBackup.count(context)) }

    /** A fresh login token for the selected channel, or null (the reason goes into [error]). */
    suspend fun token(): String? {
        if (email == null) {
            error = "Connect a channel first"
            return null
        }
        return when (val t = YouTubeAuthManager.getFreshAccessToken(context, email)) {
            is YouTubeAuthManager.TokenResult.Success -> t.accessToken
            is YouTubeAuthManager.TokenResult.NeedsUserAction -> {
                error = "Permission expired — reconnect the channel in Settings"
                null
            }
            is YouTubeAuthManager.TokenResult.Error -> {
                error = t.message
                null
            }
        }
    }

    fun load() {
        if (loading) return
        scope.launch {
            loading = true
            error = null
            val t = token()
            if (t != null) {
                if (uploadsId == null) {
                    error = "Video list not loaded — open Home first"
                } else {
                    when (val r = YouTubeVideoManager.listAll(t, uploadsId)) {
                        is YtResult.Ok -> {
                            videos = r.value
                            if (channelInfo == null) {
                                val ci = YouTubeVideoManager.channelInfo(t)
                                if (ci is YtResult.Ok) channelInfo = ci.value
                            }
                        }
                        is YtResult.Fail -> error = r.message
                    }
                }
            }
            loading = false
        }
    }

    fun startFix(req: FixRequest) {
        scope.launch {
            fixOpen = true
            fixRunning = true
            fixCancel = false
            fixText = "Starting…"
            com.vellora.cut.autogen.render.RenderKeepAliveService.start(context, "Changing titles…")
            try {
                val t = token()
                if (t == null) {
                    fixText = "⚠ ${error ?: "Login failed — remove and reconnect the channel in Settings"}"
                } else {
                    val report = autoRetitle(
                        context, req.groups, req.keepOldest, videos, t,
                        isCancelled = { fixCancel },
                        onProgress = { fixText = it },
                        onSaved = { updated -> videos = videos.map { if (it.id == updated.id) updated else it } }
                    )
                    fixText = report.summary()
                    backupCount = TitleBackup.count(context)
                }
            } finally {
                com.vellora.cut.autogen.render.RenderKeepAliveService.stop(context)
                fixRunning = false
            }
        }
    }

    fun startRestore() {
        scope.launch {
            fixOpen = true
            fixRunning = true
            fixCancel = false
            fixText = "Restoring the old titles…"
            com.vellora.cut.autogen.render.RenderKeepAliveService.start(context, "Restoring the old titles…")
            try {
                val t = token()
                if (t == null) {
                    fixText = "⚠ ${error ?: "Login failed — remove and reconnect the channel in Settings"}"
                } else {
                    val backup = TitleBackup.load(context)
                    var restored = 0
                    var firstErr: String? = null
                    val doneIds = HashSet<String>()
                    for ((i, b) in backup.withIndex()) {
                        if (fixCancel) break
                        val cur = videos.firstOrNull { it.id == b.id } ?: continue
                        fixText = "Restoring… ${i + 1}/${backup.size}"
                        when (val res = YouTubeVideoManager.update(t, cur, b.title, b.description, cur.tags)) {
                            is YtResult.Ok -> {
                                restored++
                                doneIds.add(b.id)
                                videos = videos.map { if (it.id == res.value.id) res.value else it }
                            }
                            is YtResult.Fail -> {
                                if (firstErr == null) firstErr = res.message
                                val m = res.message.lowercase()
                                if ("quota" in m || "permission" in m || "reconnect" in m || "login" in m || "expired" in m) break
                            }
                        }
                    }
                    TitleBackup.remove(context, doneIds)
                    backupCount = TitleBackup.count(context)
                    fixText = "↩ $restored video titles restored." + (firstErr?.let { "\n⚠ $it" } ?: "")
                }
            } finally {
                com.vellora.cut.autogen.render.RenderKeepAliveService.stop(context)
                fixRunning = false
            }
        }
    }

    fun startHashtags(targets: List<ManagedVideo>) {
        scope.launch {
            fixOpen = true
            fixRunning = true
            fixCancel = false
            fixText = "Starting…"
            com.vellora.cut.autogen.render.RenderKeepAliveService.start(context, "Adding hashtags…")
            try {
                val t = token()
                if (t == null) {
                    fixText = "⚠ ${error ?: "Login failed — remove and reconnect the channel in Settings"}"
                } else {
                    TitleBackup.clear(context)
                    var changed = 0
                    var skipped = 0
                    var firstErr: String? = null
                    for ((i, v) in targets.withIndex()) {
                        if (fixCancel) break
                        val tags = deriveHashtags(v.tags)
                        val newDesc = composeDescription(splitHashtags(v.description).first, tags)
                        if (tags.isEmpty() || YouTubeVideoManager.validate(v.title, newDesc, v.tags) != null) {
                            skipped++
                            continue
                        }
                        TitleBackup.add(context, v)
                        fixText = "Adding hashtags… ${i + 1}/${targets.size}"
                        when (val res = YouTubeVideoManager.update(t, v, v.title, newDesc, v.tags)) {
                            is YtResult.Ok -> {
                                changed++
                                videos = videos.map { if (it.id == res.value.id) res.value else it }
                            }
                            is YtResult.Fail -> {
                                skipped++
                                if (firstErr == null) firstErr = res.message
                                val m = res.message.lowercase()
                                if ("quota" in m || "permission" in m || "reconnect" in m || "login" in m || "expired" in m) break
                            }
                        }
                    }
                    backupCount = TitleBackup.count(context)
                    fixText = (if (fixCancel) "⏹ Stopped. " else "") + "✅ $changed videos got hashtags." +
                        (if (skipped > 0) "\n⚠ $skipped videos skipped (no tags, or too long)." else "") +
                        (firstErr?.let { "\n⚠ $it" } ?: "") +
                        (if (changed > 0) "\n↩ The old descriptions are saved — use \"Undo\" to restore them." else "")
                }
            } finally {
                com.vellora.cut.autogen.render.RenderKeepAliveService.stop(context)
                fixRunning = false
            }
        }
    }

    fun startAddToPlaylist(choice: PlaylistChoice) {
        val targets = videos.filter { it.id in selectedIds }.sortedBy { it.publishedAt }
        if (targets.isEmpty()) return
        scope.launch {
            fixOpen = true
            fixRunning = true
            fixCancel = false
            fixText = "Starting…"
            com.vellora.cut.autogen.render.RenderKeepAliveService.start(context, "Adding videos to the playlist…")
            try {
                val t = token()
                if (t == null) {
                    fixText = "⚠ ${error ?: "Login failed — remove and reconnect the channel in Settings"}"
                    return@launch
                }
                var created: String? = null
                if (choice.existing == null) {
                    fixText = "Creating the playlist…"
                    when (val c = YouTubeVideoManager.createPlaylist(t, choice.newTitle, "", choice.privacy)) {
                        is YtResult.Ok -> created = c.value.id
                        is YtResult.Fail -> {
                            fixText = "⚠ ${c.message}"
                            return@launch
                        }
                    }
                }
                val pid: String = choice.existing?.id ?: created ?: return@launch
                val title = choice.existing?.title ?: choice.newTitle
                val already: Set<String> = when (val e = YouTubeVideoManager.playlistVideoIds(t, pid)) {
                    is YtResult.Ok -> e.value
                    is YtResult.Fail -> {
                        fixText = "⚠ ${e.message}"
                        return@launch
                    }
                }
                var added = 0
                var skipped = 0
                var failed = 0
                var firstErr: String? = null
                for ((i, v) in targets.withIndex()) {
                    if (fixCancel) break
                    if (v.id in already) {
                        skipped++
                        continue
                    }
                    fixText = "Adding to “$title”… ${i + 1}/${targets.size}"
                    when (val r = YouTubeVideoManager.addToPlaylist(t, pid, v.id)) {
                        is YtResult.Ok -> added++
                        is YtResult.Fail -> {
                            failed++
                            if (firstErr == null) firstErr = r.message
                            val m = r.message.lowercase()
                            if ("quota" in m || "permission" in m || "reconnect" in m || "login" in m || "expired" in m) break
                        }
                    }
                }
                fixText = (if (fixCancel) "⏹ Stopped. " else "") + "📂 “$title”: $added videos added" +
                    (if (skipped > 0) ", $skipped were already in it" else "") + "." +
                    (if (failed > 0) "\n⚠ $failed not added: $firstErr" else "")
                if (failed == 0 && !fixCancel) {
                    selectedIds = emptySet()
                    selecting = false
                }
            } finally {
                com.vellora.cut.autogen.render.RenderKeepAliveService.stop(context)
                fixRunning = false
            }
        }
    }

    LaunchedEffect(email, uploadsId) {
        videos = emptyList()
        if (email != null && uploadsId != null) load()
    }

    val filtered = remember(videos, query) { videos.filter { matches(it, query) } }
    val groups = remember(videos, showDuplicates, spoken) { if (showDuplicates) findDuplicates(videos, spoken) else emptyList() }
    // Which tags and hashtags the channel uses, and how many videos use each.
    val tagStats = remember(videos) {
        val counts = HashMap<String, Pair<String, Int>>()
        videos.forEach { v ->
            v.tags.map { it.trim() }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }.forEach { t ->
                val key = t.lowercase()
                val cur = counts[key]
                counts[key] = (cur?.first ?: t) to ((cur?.second ?: 0) + 1)
            }
        }
        counts.values.sortedByDescending { it.second }
    }
    val hashtagStats = remember(videos) {
        val counts = HashMap<String, Pair<String, Int>>()
        videos.forEach { v ->
            splitHashtags(v.description).second.forEach { h ->
                val key = h.lowercase()
                val cur = counts[key]
                counts[key] = (cur?.first ?: h) to ((cur?.second ?: 0) + 1)
            }
        }
        counts.values.sortedByDescending { it.second }
    }
    val noTags = videos.count { it.tags.isEmpty() }
    val noHashtags = videos.count { !hasHashtags(it) }

    PullToRefreshBox(
        isRefreshing = loading,
        onRefresh = { load() },
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ModeChip("All videos", !showDuplicates && !showTags) { showDuplicates = false; showTags = false }
                ModeChip("🔁 Duplicates", showDuplicates) { showDuplicates = true; showTags = false; selecting = false }
                ModeChip("🏷 Tags", showTags) { showTags = true; showDuplicates = false; selecting = false }
            }
            if (!showDuplicates && !showTags) OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search your videos (title, description, tag)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = YtText, unfocusedTextColor = YtText,
                    focusedBorderColor = YtAccent, unfocusedBorderColor = YtCard,
                    focusedContainerColor = YtCard, unfocusedContainerColor = YtCard
                )
            )
            Text(
                text = when {
                    showTags -> "${tagStats.size} different tags • $noTags videos have no tags • $noHashtags videos have no hashtags"
                    showDuplicates && groups.isEmpty() -> "No duplicates found ✅ (${videos.size} videos checked)"
                    showDuplicates -> "${groups.size} groups • ${groups.sumOf { it.videos.size }} similar videos. " +
                        "Review, then delete extras."
                    query.isBlank() -> "${videos.size} videos"
                    else -> "${filtered.size} / ${videos.size} videos found"
                },
                color = YtMuted, fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 6.dp)
            )
            error?.let {
                Text(text = "⚠ $it", color = YtText, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
            }
            if (videos.isEmpty() && !loading && error == null) {
                Text(text = "No videos yet.", color = YtMuted, fontSize = 13.sp)
            }
            LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (showTags) {
                    item(key = "channelInfo") {
                        val ci = channelInfo
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(YtCard).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(text = "Channel settings (read only)", color = YtText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            if (ci == null) {
                                Text(text = "Not loaded yet.", color = YtMuted, fontSize = 12.sp)
                            } else {
                                Text(text = "Name: ${ci.title}", color = YtText, fontSize = 13.sp)
                                Text(text = "Country: ${ci.country ?: "not set"}  •  Language: ${ci.language ?: "not set"}", color = YtMuted, fontSize = 12.sp)
                                Text(text = "Keywords: ${ci.keywords.ifBlank { "none" }}", color = YtMuted, fontSize = 12.sp)
                                Text(text = "Description: ${ci.description.ifBlank { "none" }.take(300)}", color = YtMuted, fontSize = 12.sp)
                                Text(text = "Change these in YouTube Studio → Customization / Settings.", color = YtMuted, fontSize = 11.sp)
                            }
                        }
                    }
                    item(key = "tagsHeader") {
                        Text(text = "Tags used on the videos (tap a tag to see its videos)", color = YtText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    items(tagStats.take(150), key = { "t-" + it.first.lowercase() }) { st ->
                        Text(
                            text = "${st.first}  •  ${st.second} videos",
                            color = YtText, fontSize = 13.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(YtCard)
                                .clickable { query = st.first; showTags = false; showDuplicates = false }
                                .padding(12.dp)
                        )
                    }
                    item(key = "hashHeader") {
                        Text(
                            text = "Hashtags used in the descriptions (tap to see its videos)",
                            color = YtText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                    if (hashtagStats.isEmpty()) {
                        item(key = "hashNone") { Text(text = "No hashtags yet.", color = YtMuted, fontSize = 12.sp) }
                    }
                    items(hashtagStats.take(100), key = { "h-" + it.first.lowercase() }) { st ->
                        Text(
                            text = "${st.first}  •  ${st.second} videos",
                            color = YtText, fontSize = 13.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(YtCard)
                                .clickable { query = st.first; showTags = false; showDuplicates = false }
                                .padding(12.dp)
                        )
                    }
                } else if (showDuplicates) {
                    item(key = "spokenCheck") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ActionButton(if (spokenBusy) "🎙 Sun raha hoon…" else "🎙 Awaaz (bol) se bhi check karo") {
                                if (!spokenBusy) scope.launch {
                                    spokenBusy = true
                                    val all = spokenCandidates(videos)
                                    val cand = all.filter { it.id !in spokenTried }.take(150)
                                    val map = spoken.toMutableMap()
                                    val tried = spokenTried.toMutableSet()
                                    var done = 0
                                    var none = 0
                                    for (v in cand) {
                                        if (v.id !in map) {
                                            val t = YouTubeTranscript.fetch(v.id, 4000)
                                            if (t == null) none++ else map[v.id] = t
                                        }
                                        tried.add(v.id)
                                        done++
                                        spokenInfo = "🎙 $done / ${cand.size} videos ke bol padhe"
                                        if (done % 15 == 0) spoken = map.toMap()
                                    }
                                    spoken = map.toMap()
                                    spokenTried = tried.toSet()
                                    val left = all.count { it.id !in tried }
                                    spokenInfo = if (all.isEmpty()) "Koi video aisi nahi jis ki length kisi aur se milti ho."
                                    else if (cand.isEmpty()) "✅ Sab ${all.size} videos pehle hi check ho chuki hain."
                                    else "✅ ${cand.size - none} videos ke bol check hue" +
                                        (if (none > 0) " • $none ke captions nahi mile (music-only ya YouTube ne roka)" else "") +
                                        (if (left > 0) "\n⏭ $left videos baqi — button dobara dabayen." else "")
                                    spokenBusy = false
                                }
                            }
                            if (spokenInfo.isNotBlank()) Text(text = spokenInfo, color = YtMuted, fontSize = 12.sp)
                        }
                    }
                    if (groups.isNotEmpty() || backupCount > 0) {
                        item(key = "fixAll") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (groups.isNotEmpty()) {
                                    ActionButton(
                                        "⚡ One button: apply new titles to all duplicates (${groups.sumOf { it.videos.size - 1 }} videos)",
                                        primary = true
                                    ) { confirmFix = FixRequest(groups.map { it.videos }, true) }
                                }
                                if (backupCount > 0) {
                                    ActionButton("↩ Undo the last change ($backupCount videos)") { confirmRestore = true }
                                }
                            }
                        }
                    }
                    groups.forEachIndexed { gi, g ->
                        item(key = "header$gi") {
                            Column(modifier = Modifier.padding(top = 8.dp)) {
                                Text(
                                    text = "Group ${gi + 1} • ${g.videos.size} videos\n" + g.reasons.joinToString(" • "),
                                    color = YtText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "⚡ Fix only this group",
                                    color = YtAccent, fontSize = 13.sp,
                                    modifier = Modifier.clickable { confirmFix = FixRequest(listOf(g.videos), true) }.padding(vertical = 6.dp)
                                )
                            }
                        }
                        val mostViews = g.videos.maxByOrNull { it.views }
                        val oldest = g.videos.minByOrNull { it.publishedAt }
                        items(g.videos, key = { "g$gi-${it.id}" }) { v ->
                            val badge = listOfNotNull(
                                if (v === mostViews) "⭐ most views" else null,
                                if (v === oldest) "🕒 oldest" else null
                            ).joinToString(" • ")
                            ManagedVideoRow(v, badge.ifBlank { null }) { editing = v }
                        }
                    }
                } else {
                    item(key = "selectBar") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ModeChip(if (selecting) "☑ Selecting" else "☐ Select videos", selecting) {
                                    selecting = !selecting
                                    if (!selecting) selectedIds = emptySet()
                                }
                                if (selecting) {
                                    ModeChip("Select all (${filtered.size})", false) { selectedIds = filtered.map { it.id }.toSet() }
                                    ModeChip("Clear", false) { selectedIds = emptySet() }
                                }
                            }
                            if (selecting) {
                                ActionButton("📂 Add ${selectedIds.size} videos to a playlist", enabled = selectedIds.isNotEmpty(), primary = true) {
                                    showPlaylist = true
                                }
                            }
                            val needHashtags = filtered.filter { it.tags.isNotEmpty() && !hasHashtags(it) }
                            if (!selecting && needHashtags.isNotEmpty()) {
                                ActionButton("# Add hashtags to ${needHashtags.size} videos (made from their tags)") {
                                    confirmHashtags = needHashtags
                                }
                            }
                            if (!selecting && backupCount > 0) {
                                ActionButton("↩ Undo the last change ($backupCount videos)") { confirmRestore = true }
                            }
                        }
                    }
                    if (query.isNotBlank() && filtered.size >= 2) {
                        item(key = "fixSearch") {
                            ActionButton("⚡ New titles for these ${filtered.size} videos", primary = true) {
                                confirmFix = FixRequest(listOf(filtered.sortedBy { it.publishedAt }), false)
                            }
                        }
                    }
                    items(filtered, key = { it.id }) { v ->
                        ManagedVideoRow(v, null, if (selecting) (v.id in selectedIds) else null) {
                            if (selecting) {
                                selectedIds = if (v.id in selectedIds) selectedIds - v.id else selectedIds + v.id
                            } else {
                                editing = v
                            }
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }

    confirmFix?.let { req ->
        val n = req.groups.sumOf { if (req.keepOldest) maxOf(it.size - 1, 0) else it.size }
        AlertDialog(
            onDismissRequest = { confirmFix = null },
            title = { Text("Change the titles of $n videos?") },
            text = {
                Text(
                    (if (req.keepOldest) "The oldest video of each group stays as it is. " else "") +
                        "The title and description of the other $n videos are written by the AI and saved straight to YouTube. " +
                        "The old titles are kept on this phone, so you can undo it. " +
                        "This can take a few minutes — keep the app open."
                )
            },
            confirmButton = { TextButton(onClick = { confirmFix = null; startFix(req) }) { Text("Yes, start") } },
            dismissButton = { TextButton(onClick = { confirmFix = null }) { Text("No") } }
        )
    }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text("Restore the old titles?") },
            text = { Text("The old title and description of the $backupCount videos changed last time will be put back on YouTube.") },
            confirmButton = { TextButton(onClick = { confirmRestore = false; startRestore() }) { Text("Yes, restore") } },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("No") } }
        )
    }

    if (fixOpen) {
        Dialog(
            onDismissRequest = { if (!fixRunning) fixOpen = false },
            properties = DialogProperties(dismissOnBackPress = !fixRunning, dismissOnClickOutside = false)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(YtCard).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(text = fixText, color = YtText, fontSize = 14.sp)
                if (fixRunning) {
                    ActionButton("⏹ Stop") { fixCancel = true }
                } else {
                    ActionButton("OK", primary = true) { fixOpen = false }
                }
            }
        }
    }

    confirmHashtags?.let { targets ->
        AlertDialog(
            onDismissRequest = { confirmHashtags = null },
            title = { Text("Add hashtags to ${targets.size} videos?") },
            text = {
                Text(
                    "Up to 5 hashtags, made from each video's own tags, are added at the end of its description. " +
                        "Titles and tags stay as they are. The old descriptions are kept on this phone, so you can undo it."
                )
            },
            confirmButton = { TextButton(onClick = { confirmHashtags = null; startHashtags(targets) }) { Text("Yes, add") } },
            dismissButton = { TextButton(onClick = { confirmHashtags = null }) { Text("No") } }
        )
    }

    if (showPlaylist) {
        PlaylistDialog(
            count = selectedIds.size,
            tokenProvider = { token() },
            onChoose = { choice ->
                showPlaylist = false
                startAddToPlaylist(choice)
            },
            onDismiss = { showPlaylist = false }
        )
    }

    editing?.let { current ->
        EditVideoDialog(
            video = current,
            tokenProvider = { token() },
            onPlay = onPlay,
            onSaved = { updated ->
                videos = videos.map { if (it.id == updated.id) updated else it }
                editing = null
            },
            onDeleted = { id ->
                videos = videos.filter { it.id != id }
                editing = null
            },
            onDismiss = { editing = null }
        )
    }
}


private fun parseBulk(text: String): Map<String, Pair<String, String>> {
    val start = text.indexOf('[')
    val end = text.lastIndexOf(']')
    if (start < 0 || end <= start) return emptyMap()
    return try {
        val arr = JSONArray(text.substring(start, end + 1))
        val out = HashMap<String, Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isNotBlank()) out[id] = o.optString("title").trim().take(100) to o.optString("description").trim()
        }
        out
    } catch (e: Exception) {
        emptyMap()
    }
}

private fun cleanHashtag(raw: String): String? {
    val t = raw.trim().trimStart('#').replace(Regex("[^\\p{L}\\p{N}_]"), "")
    return if (t.isBlank() || t.length > 60) null else "#$t"
}

private fun cleanHashtags(list: List<String>): List<String> =
    list.mapNotNull { cleanHashtag(it) }.distinctBy { it.lowercase() }

/** Splits a description into its text and the hashtags written on its last line(s). */
private fun splitHashtags(desc: String): Pair<String, List<String>> {
    val lines = desc.trimEnd().split("\n").toMutableList()
    val found = ArrayList<String>()
    while (lines.isNotEmpty()) {
        val last = lines.last().trim()
        if (last.isEmpty()) {
            lines.removeAt(lines.size - 1)
            continue
        }
        val words = last.split(Regex("\\s+"))
        if (words.all { it.startsWith("#") && it.length > 1 }) {
            found.addAll(0, words)
            lines.removeAt(lines.size - 1)
        } else {
            break
        }
    }
    return lines.joinToString("\n").trimEnd() to cleanHashtags(found)
}

/** The text with the hashtags on its own last line — where YouTube reads hashtags from. */
private fun composeDescription(body: String, hashtags: List<String>): String =
    body.trimEnd() + (if (hashtags.isNotEmpty()) (if (body.isBlank()) "" else "\n\n") + hashtags.joinToString(" ") else "")

/** Hashtags made from a video's tags: spaces removed ("success story" → #successstory), the first [max] of them. */
private fun deriveHashtags(tags: List<String>, max: Int = 5): List<String> =
    cleanHashtags(tags.map { it.replace(" ", "") }).take(max)

/** Keeps the hashtags a description already has; otherwise adds some made from the tags. */
private fun ensureHashtags(desc: String, tags: List<String>): String {
    val (body, existing) = splitHashtags(desc)
    return if (existing.isNotEmpty()) desc else composeDescription(body, deriveHashtags(tags))
}

private fun hasHashtags(v: ManagedVideo): Boolean = splitHashtags(v.description).second.isNotEmpty()

private class FixRequest(val groups: List<List<ManagedVideo>>, val keepOldest: Boolean)

private class FixReport {
    var changed = 0
    var skipped = 0
    var firstError: String? = null
    var cancelled = false
    fun summary(): String = buildString {
        if (cancelled) append("⏹ Stopped. ")
        append("✅ $changed video titles changed.")
        if (skipped > 0) append("\n⚠ $skipped videos not changed (the new title matched another video, or the AI gave none) — press the button again, the rest will be fixed.")
        firstError?.let { append("\n⚠ $it") }
        if (changed > 0) append("\n↩ The old titles are saved on this phone — use \"Undo\" to restore them.")
    }
}

private class BackupEntry(val id: String, val title: String, val description: String)

/** The old title/description of every video changed by the LAST one-button run, kept on the phone so it can be undone. */
private object TitleBackup {
    private const val PREFS = "ytiq_title_backup"
    private const val KEY = "batch"
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readArray(c: Context): JSONArray =
        try { JSONArray(prefs(c).getString(KEY, "[]")) } catch (e: Exception) { JSONArray() }

    fun clear(c: Context) { prefs(c).edit().remove(KEY).apply() }

    fun add(c: Context, v: ManagedVideo) {
        val arr = readArray(c)
        for (i in 0 until arr.length()) if (arr.optJSONObject(i)?.optString("id") == v.id) return
        arr.put(JSONObject().put("id", v.id).put("title", v.title).put("description", v.description))
        prefs(c).edit().putString(KEY, arr.toString()).apply()
    }

    fun load(c: Context): List<BackupEntry> {
        val arr = readArray(c)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            BackupEntry(o.optString("id"), o.optString("title"), o.optString("description"))
        }
    }

    fun count(c: Context): Int = readArray(c).length()

    fun remove(c: Context, ids: Set<String>) {
        val arr = readArray(c)
        val keep = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") !in ids) keep.put(o)
        }
        prefs(c).edit().putString(KEY, keep.toString()).apply()
    }
}

/**
 * The one-button job: for every duplicate group the AI writes a different, related title (and description) for each
 * video, in chunks of 6, and every video is saved to YouTube straight away. A title that would again match another
 * video's title is skipped. The old text of each video is stored first so the whole run can be undone.
 */
private suspend fun autoRetitle(
    context: Context,
    groups: List<List<ManagedVideo>>,
    keepOldest: Boolean,
    allVideos: List<ManagedVideo>,
    token: String,
    isCancelled: () -> Boolean,
    onProgress: (String) -> Unit,
    onSaved: (ManagedVideo) -> Unit
): FixReport {
    val report = FixReport()
    TitleBackup.clear(context)
    val taken = HashSet<String>(allVideos.map { normText(it.title) })
    val total = groups.sumOf { if (keepOldest) maxOf(it.size - 1, 0) else it.size }
    var done = 0
    outer@ for ((gi, group) in groups.withIndex()) {
        val keptTitle = if (keepOldest) group.firstOrNull()?.title else null
        val targets = if (keepOldest) group.drop(1) else group
        val newInGroup = ArrayList<String>()
        for (chunk in targets.chunked(6)) {
            if (isCancelled()) {
                report.cancelled = true
                break@outer
            }
            onProgress("Group ${gi + 1}/${groups.size} • $done/$total videos • the AI is writing…")
            val spokenById = HashMap<String, String>()
            for (v in chunk) YouTubeTranscript.fetch(v.id, 300)?.let { spokenById[v.id] = it }
            val prompt = buildString {
                append("Below are several copies of the same video (duplicate videos) whose titles or descriptions are alike. ")
                append("For each video write a DIFFERENT new title and a DIFFERENT new description so that no two videos stay alike, ")
                append("while every one stays related to the video's real topic.\n")
                append("Rules:\n")
                append("- Every title under 100 characters, clickable, in the same language and the same script as the existing titles.\n")
                append("- Every title takes a different angle and starts with different words; it must not copy the old title or each other.\n")
                append("- Do not change the real topic. Do not add any new story, name, remedy or promise that is not in the old title/description.\n")
                if (spokenById.isNotEmpty()) {
                    append("- Some videos have a \"Said in the video\" excerpt (auto captions: may contain mistakes and may use a different script). Use it only to understand what the video is really about; never copy it, and still write in the script of the existing titles.\n")
                }
                append("- Every description is different: 2 short paragraphs, under 500 characters in total, and never repeats a sentence of another description. Do not put hashtags in the description.\n")
                val avoid = (listOfNotNull(keptTitle) + newInGroup).take(12)
                if (avoid.isNotEmpty()) {
                    append("- These titles already exist; the new titles must not resemble them:\n")
                    avoid.forEach { append("  * ").append(it).append("\n") }
                }
                append("\nVideos to write for:\n")
                chunk.forEachIndexed { i, v ->
                    val said = spokenById[v.id]
                    val saidPart = if (said != null) " | Said in the video: $said" else ""
                    append("${i + 1}) ID: ${v.id} | Title: ${v.title} | Description: ${v.description.take(300).replace('\n', ' ')} | Tags: ${v.tags.take(6).joinToString(", ")}$saidPart\n")
                }
                append("\nAnswer ONLY with a JSON array, no other words:\n")
                append("[{\"id\":\"<ID>\",\"title\":\"...\",\"description\":\"...\"}]")
            }
            val parsed = when (val ai = YtiqAi.text(context, prompt)) {
                is YtiqAiResult.Ok -> parseBulk(ai.text)
                is YtiqAiResult.Fail -> {
                    report.firstError = ai.message
                    break@outer
                }
            }
            for (v in chunk) {
                if (isCancelled()) {
                    report.cancelled = true
                    break@outer
                }
                val p = parsed[v.id]
                val newTitle = p?.first?.trim().orEmpty()
                val norm = normText(newTitle)
                if (newTitle.isBlank() || YouTubeVideoManager.validate(newTitle, v.description, v.tags) != null || norm in taken) {
                    report.skipped++
                    done++
                    continue
                }
                // The description (the AI's, else the old one) always ends with hashtags made from the video's tags.
                val candidates = listOf(p?.second?.trim().orEmpty(), v.description).filter { it.isNotBlank() }.map { ensureHashtags(it, v.tags) }
                val newDesc = candidates.firstOrNull { YouTubeVideoManager.validate(newTitle, it, v.tags) == null } ?: v.description
                TitleBackup.add(context, v)
                onProgress("Group ${gi + 1}/${groups.size} • ${done + 1}/$total videos • saving to YouTube…")
                when (val res = YouTubeVideoManager.update(token, v, newTitle, newDesc, v.tags)) {
                    is YtResult.Ok -> {
                        taken.add(norm)
                        newInGroup.add(newTitle)
                        report.changed++
                        onSaved(res.value)
                    }
                    is YtResult.Fail -> {
                        report.skipped++
                        if (report.firstError == null) report.firstError = res.message
                        val m = res.message.lowercase()
                        if ("quota" in m || "permission" in m || "reconnect" in m || "login" in m || "expired" in m) break@outer
                    }
                }
                done++
            }
        }
    }
    return report
}

private class PlaylistChoice(val existing: PlaylistInfo?, val newTitle: String, val privacy: String)

@Composable
private fun PlaylistDialog(
    count: Int,
    tokenProvider: suspend () -> String?,
    onChoose: (PlaylistChoice) -> Unit,
    onDismiss: () -> Unit
) {
    var playlists by remember { mutableStateOf<List<PlaylistInfo>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var newTitle by remember { mutableStateOf("") }
    var privacy by remember { mutableStateOf("public") }

    LaunchedEffect(Unit) {
        val t = tokenProvider()
        if (t == null) {
            message = "⚠ Login missing — reconnect the channel in Settings"
            playlists = emptyList()
        } else {
            when (val r = YouTubeVideoManager.listPlaylists(t)) {
                is YtResult.Ok -> playlists = r.value
                is YtResult.Fail -> {
                    message = "⚠ ${r.message}"
                    playlists = emptyList()
                }
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(YtBg)
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Add $count videos to a playlist", color = YtText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(text = "✕", color = YtText, fontSize = 20.sp, modifier = Modifier.clickable { onDismiss() }.padding(8.dp))
            }
            message?.let { Text(text = it, color = YtText, fontSize = 13.sp) }
            Text(text = "New playlist", color = YtMuted, fontSize = 12.sp)
            OutlinedTextField(
                value = newTitle, onValueChange = { newTitle = it },
                label = { Text("Playlist name") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = YtText, unfocusedTextColor = YtText,
                    focusedBorderColor = YtAccent, unfocusedBorderColor = YtCard,
                    focusedContainerColor = YtCard, unfocusedContainerColor = YtCard,
                    focusedLabelColor = YtMuted, unfocusedLabelColor = YtMuted
                )
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeChip("Public", privacy == "public") { privacy = "public" }
                ModeChip("Unlisted", privacy == "unlisted") { privacy = "unlisted" }
                ModeChip("Private", privacy == "private") { privacy = "private" }
            }
            ActionButton("➕ Create and add the videos", enabled = newTitle.isNotBlank(), primary = true) {
                onChoose(PlaylistChoice(null, newTitle.trim(), privacy))
            }
            Text(text = "Or pick an existing playlist", color = YtMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            val list = playlists
            if (list == null) {
                Text(text = "Loading…", color = YtMuted, fontSize = 13.sp)
            } else if (list.isEmpty()) {
                Text(text = "No playlists yet.", color = YtMuted, fontSize = 13.sp)
            } else {
                list.forEach { pl ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(YtCard)
                            .clickable { onChoose(PlaylistChoice(pl, pl.title, pl.privacy)) }
                            .padding(14.dp)
                    ) {
                        Text(text = pl.title, color = YtText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(text = "${pl.itemCount} videos • ${pl.privacy}", color = YtMuted, fontSize = 11.sp)
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) YtAccent else YtCard
    ) {
        Text(text = label, color = YtText, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

@Composable
private fun ManagedVideoRow(v: ManagedVideo, badge: String?, selected: Boolean? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(YtCard)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected != null) {
            Text(text = if (selected) "☑" else "☐", color = YtText, fontSize = 22.sp, modifier = Modifier.padding(end = 10.dp))
        }
        RemoteImage(
            url = v.thumbUrl,
            modifier = Modifier.width(112.dp).height(63.dp).clip(RoundedCornerShape(10.dp))
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = v.title, color = YtText, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val privacy = when (v.privacy) {
                "public" -> "Public"
                "unlisted" -> "Unlisted"
                "private" -> "Private"
                else -> v.privacy
            }
            Text(
                text = "${formatCount(v.views)} views • $privacy • ${v.publishedAt.take(10)} • ${fmtDuration(v.durationSec)}",
                color = YtMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp)
            )
            Text(text = "ID: ${v.id}", color = YtMuted, fontSize = 11.sp)
            val seo = remember(v.id, v.title, v.description, v.tags) { YtiqSeo.analyze(v.title, v.description, v.tags).score }
            Text(text = "SEO $seo/100", color = YtiqSeo.color(seo), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            if (badge != null) Text(text = badge, color = YtText, fontSize = 11.sp)
        }
    }
}

@Composable
private fun EditVideoDialog(
    video: ManagedVideo,
    tokenProvider: suspend () -> String?,
    onPlay: (String, String) -> Unit,
    onSaved: (ManagedVideo) -> Unit,
    onDeleted: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember(video.id) { mutableStateOf(video.title) }
    val splitInitial = remember(video.id) { splitHashtags(video.description) }
    var description by remember(video.id) { mutableStateOf(splitInitial.first) }
    var hashtagsText by remember(video.id) { mutableStateOf(splitInitial.second.joinToString(" ")) }
    var tagsText by remember(video.id) { mutableStateOf(video.tags.joinToString(", ")) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun parsedTags(): List<String> =
        tagsText.split(',', '\u060C', '\n').map { it.trim().trimStart('#').trim() }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }

    fun parsedHashtags(): List<String> = cleanHashtags(hashtagsText.split(Regex("[\\s,]+")))

    fun save() {
        if (busy) return
        val tags = parsedTags()
        val hashtags = parsedHashtags()
        val finalDescription = composeDescription(description, hashtags)
        val problem = if (hashtags.size > 15) "YouTube ignores all hashtags when there are more than 15 (now ${hashtags.size})"
        else YouTubeVideoManager.validate(title.trim(), finalDescription, tags)
        if (problem != null) {
            message = "⚠ $problem"
            return
        }
        scope.launch {
            busy = true
            message = null
            val t = tokenProvider()
            if (t == null) {
                message = "⚠ Login missing — reconnect the channel in Settings"
            } else {
                when (val r = YouTubeVideoManager.update(t, video, title.trim(), finalDescription, tags)) {
                    is YtResult.Ok -> {
                        busy = false
                        onSaved(r.value)
                        return@launch
                    }
                    is YtResult.Fail -> message = "⚠ ${r.message}"
                }
            }
            busy = false
        }
    }

    fun improveWithAi() {
        if (busy) return
        scope.launch {
            busy = true
            message = "AI is writing…"
            val spoken = YouTubeTranscript.fetch(video.id, 1500)
            val spokenPart = if (spoken != null) {
                "\n\nWhat is actually said in the video (auto captions; may contain mistakes and may be written in a different script — " +
                    "use it only to understand the real topic, and still write in the same language and script as the original title):\n$spoken"
            } else ""
            val prompt = "Below are a YouTube video's title and description. Rewrite them for better SEO: " +
                "the title clickable and under 100 characters, the description in 2-3 short paragraphs, 10 to 15 tags and 3 to 5 hashtags. " +
                "Write in the same language and script as the original title, and do not change the video's real topic, " +
                "do not add any new story or claim.\n\nTitle: ${title.trim()}\n\nDescription:\n${description.take(1500)}$spokenPart\n\n" +
                "Answer in exactly this format and nothing else:\nTITLE: <title>\nDESCRIPTION: <description>\nTAGS: <comma-separated tags>\nHASHTAGS: <space-separated hashtags>"
            when (val ai = YtiqAi.text(context, prompt)) {
                is YtiqAiResult.Fail -> message = "⚠ ${ai.message}"
                is YtiqAiResult.Ok -> {
                    val m = Regex("(?is)TITLE:\\s*(.*?)\\s*DESCRIPTION:\\s*(.*?)\\s*TAGS:\\s*(.*)").find(ai.text)
                    if (m == null) {
                        message = "⚠ Could not understand the AI's answer — try again"
                    } else {
                        title = m.groupValues[1].trim().take(100)
                        val parts = m.groupValues[3].split(Regex("(?i)HASHTAGS:"), limit = 2)
                        tagsText = parts[0].trim()
                        val aiDesc = splitHashtags(m.groupValues[2].trim())
                        description = aiDesc.first
                        val aiHashtags = cleanHashtags(parts.getOrNull(1).orEmpty().split(Regex("[\\s,]+")))
                        hashtagsText = (aiHashtags.ifEmpty { aiDesc.second }.ifEmpty { deriveHashtags(parsedTags()) }).joinToString(" ")
                        message = "AI wrote a new version — review it and tap Save"
                    }
                }
            }
            busy = false
        }
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(YtBg)
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Edit video", color = YtText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "✕", color = YtText, fontSize = 20.sp,
                    modifier = Modifier.clickable(enabled = !busy) { onDismiss() }.padding(8.dp)
                )
            }
            val clipboard = LocalClipboardManager.current
            Text(
                text = "ID: ${video.id}  •  ${fmtDuration(video.durationSec)}  •  tap to copy",
                color = YtMuted, fontSize = 12.sp,
                modifier = Modifier.clickable {
                    clipboard.setText(AnnotatedString(video.id))
                    message = "ID copied: ${video.id}"
                }
            )
            val fieldColors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = YtText, unfocusedTextColor = YtText,
                focusedBorderColor = YtAccent, unfocusedBorderColor = YtCard,
                focusedContainerColor = YtCard, unfocusedContainerColor = YtCard,
                focusedLabelColor = YtMuted, unfocusedLabelColor = YtMuted
            )
            OutlinedTextField(
                value = title, onValueChange = { title = it },
                label = { Text("Title (${title.length}/100)") },
                modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 4, enabled = !busy, colors = fieldColors
            )
            OutlinedTextField(
                value = description, onValueChange = { description = it },
                label = { Text("Description") },
                modifier = Modifier.fillMaxWidth(), minLines = 6, maxLines = 14, enabled = !busy, colors = fieldColors
            )
            OutlinedTextField(
                value = tagsText, onValueChange = { tagsText = it },
                label = { Text("Tags (comma-separated)") },
                modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5, enabled = !busy, colors = fieldColors
            )
            OutlinedTextField(
                value = hashtagsText, onValueChange = { hashtagsText = it },
                label = { Text("Hashtags (space-separated, max 15 — added at the end of the description)") },
                modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 4, enabled = !busy, colors = fieldColors
            )
            Text(
                text = "🏷 Make hashtags from the tags",
                color = YtAccent, fontSize = 13.sp,
                modifier = Modifier.clickable(enabled = !busy) { hashtagsText = deriveHashtags(parsedTags()).joinToString(" ") }.padding(vertical = 4.dp)
            )
            YtiqSeoCard(YtiqSeo.analyze(title, composeDescription(description, parsedHashtags()), tagsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
            YtiqLanguagesSection(video, tokenProvider)
            message?.let { Text(text = it, color = YtText, fontSize = 13.sp) }

            ActionButton(if (busy) "Ruko…" else "💾 Save (to YouTube)", enabled = !busy, primary = true) { save() }
            ActionButton("🤖 Improve with AI", enabled = !busy) { improveWithAi() }
            ActionButton("▶ Play video", enabled = !busy) { onPlay(video.id, video.title) }
            ActionButton("🗑 Delete video", enabled = !busy) { confirmDelete = true }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete video?") },
            text = { Text("\"${video.title}\" will be permanently deleted from YouTube.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        busy = true
                        message = null
                        val t = tokenProvider()
                        if (t == null) {
                            message = "⚠ Login missing — reconnect the channel in Settings"
                        } else {
                            when (val r = YouTubeVideoManager.delete(t, video.id)) {
                                is YtResult.Ok -> {
                                    busy = false
                                    onDeleted(video.id)
                                    return@launch
                                }
                                is YtResult.Fail -> message = "⚠ ${r.message}"
                            }
                        }
                        busy = false
                    }
                }) { Text("Haan, delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("No") } }
        )
    }
}

@Composable
private fun ActionButton(label: String, enabled: Boolean = true, primary: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        color = if (primary) YtAccent else YtCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
            Text(text = label, color = YtText, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
    }
}
