package com.vellora.cut.autogen.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vellora.cut.autogen.network.AnalyticsTable
import com.vellora.cut.autogen.network.YouTubeAccounts
import com.vellora.cut.autogen.network.YouTubeAnalytics
import com.vellora.cut.autogen.network.YouTubeAuthManager
import com.vellora.cut.autogen.network.YtResult
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private class StDay(val date: String, val views: Double, val hours: Double, val subs: Double)

private class StTop(
    val id: String,
    val title: String,
    val views: Double,
    val hours: Double,
    val avgSec: Double,
    val avgPct: Double,
    val subs: Double,
    val impressions: Double?,
    val ctr: Double?
)

private class StData(
    val days: List<StDay>,
    val totals: Map<String, Double>,
    val prev: Map<String, Double>?,
    val top: List<StTop>,
    val traffic: List<Pair<String, Double>>
)

private fun dayString(offsetDays: Int): String {
    val c = Calendar.getInstance()
    c.add(Calendar.DAY_OF_YEAR, offsetDays)
    return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)
}

private fun num(s: String?): Double = s?.toDoubleOrNull() ?: 0.0

private fun fmt(n: Double): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000)
    n >= 10_000 -> "%.1fK".format(n / 1_000)
    n >= 1_000 -> "%,d".format(n.toLong())
    else -> n.toLong().toString()
}

private fun fmtHours(minutes: Double): String {
    val h = minutes / 60.0
    return if (h >= 100) "%,d".format(h.toLong()) else "%.1f".format(h)
}

private fun fmtDuration(sec: Double): String {
    val s = sec.toLong()
    return "${s / 60}:${"%02d".format(s % 60)}"
}

private fun trafficName(code: String): String = when (code) {
    "YT_SEARCH" -> "YouTube search"
    "SUGGESTED_VIDEO" -> "Suggested videos"
    "RELATED_VIDEO" -> "Suggested videos"
    "BROWSE" -> "Browse features (Home)"
    "EXT_URL" -> "External websites"
    "NO_LINK_OTHER" -> "Direct or unknown"
    "NO_LINK_EMBEDDED" -> "Embedded players"
    "NOTIFICATION" -> "Notifications"
    "PLAYLIST" -> "Playlists"
    "SHORTS" -> "Shorts feed"
    "YT_CHANNEL" -> "Channel pages"
    "END_SCREEN" -> "End screens"
    "YT_OTHER_PAGE" -> "Other YouTube pages"
    "SUBSCRIBER" -> "Subscriptions feed"
    "CAMPAIGN_CARD" -> "Cards"
    "ADVERTISING" -> "Ads"
    "HASHTAGS" -> "Hashtag pages"
    "LIVE_REDIRECT" -> "Live redirects"
    else -> code.lowercase(Locale.US).replace('_', ' ').replaceFirstChar { it.uppercase() }
}

private fun totalsOf(t: AnalyticsTable): Map<String, Double> {
    val row = t.asMaps().firstOrNull() ?: return emptyMap()
    return row.mapValues { num(it.value) }
}

/**
 * YouTube Studio's own numbers for the connected channel: views, watch time and new subscribers per day (with a
 * graph), change against the period before, the best videos with how long people watch them, impressions and
 * click-through rate, and where viewers come from.
 */
@Composable
fun YtiqStudioScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var range by remember { mutableStateOf(28) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var data by remember { mutableStateOf<StData?>(null) }
    var graphMetric by remember { mutableStateOf("views") }

    fun load() {
        if (loading) return
        scope.launch {
            loading = true
            error = null
            data = null
            val key = YouTubeAccounts.selectedEmail(context)
            if (key == null) {
                error = "Connect a channel first (Settings)"
                loading = false
                return@launch
            }
            val token = when (val t = YouTubeAuthManager.getFreshAccessToken(context, key)) {
                is YouTubeAuthManager.TokenResult.Success -> t.accessToken
                is YouTubeAuthManager.TokenResult.NeedsUserAction -> {
                    error = "Permission expired — remove the channel in Settings and connect it again"
                    null
                }
                is YouTubeAuthManager.TokenResult.Error -> {
                    error = t.message
                    null
                }
            }
            if (token == null) {
                loading = false
                return@launch
            }
            val start = dayString(-(range - 1))
            val end = dayString(0)
            val daily = YouTubeAnalytics.query(
                token, start, end, "views,estimatedMinutesWatched,subscribersGained", dimensions = "day", sort = "day"
            )
            if (daily is YtResult.Fail) {
                error = daily.message
                loading = false
                return@launch
            }
            val days = (daily as YtResult.Ok).value.asMaps().map {
                StDay(
                    date = it["day"].orEmpty(),
                    views = num(it["views"]),
                    hours = num(it["estimatedMinutesWatched"]) / 60.0,
                    subs = num(it["subscribersGained"])
                )
            }
            val totalMetrics = "views,estimatedMinutesWatched,averageViewDuration,subscribersGained,subscribersLost,likes"
            val totals = (YouTubeAnalytics.query(token, start, end, totalMetrics) as? YtResult.Ok)?.value?.let { totalsOf(it) }
                ?: emptyMap()
            val prev = (YouTubeAnalytics.query(token, dayString(-(2 * range - 1)), dayString(-range), totalMetrics) as? YtResult.Ok)
                ?.value?.let { totalsOf(it) }

            val topRows = (YouTubeAnalytics.query(
                token, start, end,
                "views,estimatedMinutesWatched,averageViewDuration,averageViewPercentage,subscribersGained",
                dimensions = "video", sort = "-views", maxResults = 10
            ) as? YtResult.Ok)?.value?.asMaps().orEmpty()

            // Impressions and click-through rate (optional: left out if YouTube does not answer for this channel).
            val reach = (YouTubeAnalytics.query(
                token, start, end, "videoThumbnailImpressions,videoThumbnailImpressionsClickRate",
                dimensions = "video", sort = "-videoThumbnailImpressions", maxResults = 25
            ) as? YtResult.Ok)?.value?.asMaps().orEmpty()
            val reachById = reach.associateBy { it["video"].orEmpty() }
            // CTR comes either as a percentage (4.8) or a fraction (0.048): if no value is above 1, it is a fraction.
            val ctrIsFraction = reach.isNotEmpty() && reach.all { num(it["videoThumbnailImpressionsClickRate"]) <= 1.0 }

            val titles = YouTubeAnalytics.titles(token, topRows.map { it["video"].orEmpty() })
            val top = topRows.map {
                val id = it["video"].orEmpty()
                val r = reachById[id]
                StTop(
                    id = id,
                    title = titles[id]?.takeIf { t -> t.isNotBlank() } ?: id,
                    views = num(it["views"]),
                    hours = num(it["estimatedMinutesWatched"]) / 60.0,
                    avgSec = num(it["averageViewDuration"]),
                    avgPct = num(it["averageViewPercentage"]),
                    subs = num(it["subscribersGained"]),
                    impressions = r?.get("videoThumbnailImpressions")?.toDoubleOrNull(),
                    ctr = r?.get("videoThumbnailImpressionsClickRate")?.toDoubleOrNull()?.let { c -> if (ctrIsFraction) c * 100.0 else c }
                )
            }

            val traffic = (YouTubeAnalytics.query(
                token, start, end, "views", dimensions = "insightTrafficSourceType", sort = "-views"
            ) as? YtResult.Ok)?.value?.asMaps().orEmpty()
                .map { trafficName(it["insightTrafficSourceType"].orEmpty()) to num(it["views"]) }

            data = StData(days, totals, prev, top, traffic)
            loading = false
        }
    }

    LaunchedEffect(range) { load() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(YtBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(text = "Studio numbers", color = YtText, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            text = "The real numbers from YouTube Studio for your connected channel. They can be a day or two behind.",
            color = YtMuted,
            fontSize = 14.sp
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            for (d in listOf(7, 28, 90)) {
                StChip("$d days", selected = range == d, modifier = Modifier.weight(1f)) {
                    if (!loading) range = d
                }
            }
            StChip("↻", selected = false, modifier = Modifier.weight(0.6f)) { load() }
        }

        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(color = YtAccent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                Text(text = "Reading your Studio numbers…", color = YtMuted, fontSize = 14.sp)
            }
        }

        error?.let {
            Surface(shape = RoundedCornerShape(14.dp), color = YtCard, modifier = Modifier.fillMaxWidth()) {
                Text(text = "⚠ $it", color = Color(0xFFFF6B6B), fontSize = 14.sp, modifier = Modifier.padding(14.dp))
            }
        }

        data?.let { d ->
            // ---- totals with change against the period before
            val t = d.totals
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                StStat("Views", fmt(t["views"] ?: 0.0), change(t["views"], d.prev?.get("views")), Modifier.weight(1f))
                StStat(
                    "Watch time (hours)", fmtHours(t["estimatedMinutesWatched"] ?: 0.0),
                    change(t["estimatedMinutesWatched"], d.prev?.get("estimatedMinutesWatched")), Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                StStat(
                    "Avg view duration", fmtDuration(t["averageViewDuration"] ?: 0.0),
                    change(t["averageViewDuration"], d.prev?.get("averageViewDuration")), Modifier.weight(1f)
                )
                val net = (t["subscribersGained"] ?: 0.0) - (t["subscribersLost"] ?: 0.0)
                val prevNet = d.prev?.let { (it["subscribersGained"] ?: 0.0) - (it["subscribersLost"] ?: 0.0) }
                StStat(
                    "Subscribers (net)", (if (net >= 0) "+" else "") + net.toLong(),
                    change(net, prevNet), Modifier.weight(1f)
                )
            }

            // ---- graph
            Surface(shape = RoundedCornerShape(16.dp), color = YtCard, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        StChip("Views", graphMetric == "views", Modifier.weight(1f)) { graphMetric = "views" }
                        StChip("Hours", graphMetric == "hours", Modifier.weight(1f)) { graphMetric = "hours" }
                        StChip("New subs", graphMetric == "subs", Modifier.weight(1f)) { graphMetric = "subs" }
                    }
                    val values = d.days.map {
                        when (graphMetric) {
                            "hours" -> it.hours
                            "subs" -> it.subs
                            else -> it.views
                        }
                    }
                    val unit = if (graphMetric == "hours") "hours" else ""
                    val peak = values.maxOrNull() ?: 0.0
                    Text(
                        text = "Per day • highest: " + (if (graphMetric == "hours") "%.1f".format(peak) else fmt(peak)) + " $unit",
                        color = YtMuted,
                        fontSize = 13.sp
                    )
                    if (values.isEmpty() || peak <= 0.0) {
                        Text(text = "No numbers in this period yet.", color = YtMuted, fontSize = 14.sp)
                    } else {
                        Canvas(modifier = Modifier.fillMaxWidth().height(150.dp)) {
                            val n = values.size
                            val slot = size.width / n
                            val barW = slot * 0.72f
                            values.forEachIndexed { i, v ->
                                val h = (v / peak * size.height).toFloat()
                                drawRect(
                                    color = YtAccent,
                                    topLeft = Offset(i * slot + (slot - barW) / 2f, size.height - h),
                                    size = Size(barW, h)
                                )
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(text = d.days.first().date, color = YtMuted, fontSize = 12.sp)
                            Text(text = d.days.last().date, color = YtMuted, fontSize = 12.sp)
                        }
                    }
                }
            }

            // ---- best videos
            if (d.top.isNotEmpty()) {
                Text(text = "🏆 Best videos in this period", color = YtText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                d.top.forEachIndexed { i, v ->
                    Surface(shape = RoundedCornerShape(16.dp), color = YtCard, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "${i + 1}. ${v.title}",
                                color = YtText,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${fmt(v.views)} ${if (v.views == 1.0) "view" else "views"} • ${fmtHours(v.hours * 60.0)} h watched • +${v.subs.toLong()} subs",
                                color = YtMuted,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "People watch ${fmtDuration(v.avgSec)} on average (${"%.0f".format(v.avgPct)}% of the video)",
                                color = YtMuted,
                                fontSize = 13.sp
                            )
                            if (v.impressions != null && v.ctr != null) {
                                Text(
                                    text = "Thumbnail shown ${fmt(v.impressions)} times • click rate ${"%.1f".format(v.ctr)}%",
                                    color = YtMuted,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }

            // ---- where viewers come from
            if (d.traffic.isNotEmpty()) {
                val sum = d.traffic.sumOf { it.second }.coerceAtLeast(1.0)
                Surface(shape = RoundedCornerShape(16.dp), color = YtCard, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(text = "🧭 Where viewers come from", color = YtText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        d.traffic.take(8).forEach { (name, views) ->
                            val share = (views / sum).toFloat()
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(text = name, color = YtText, fontSize = 14.sp)
                                    Text(text = "${"%.0f".format(share * 100f)}% • ${fmt(views)}", color = YtMuted, fontSize = 13.sp)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(YtTrack)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(share.coerceIn(0.02f, 1f))
                                            .height(6.dp)
                                            .background(YtAccent)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

/** "▲ 12%" / "▼ 5%" against the period before, or null when there is nothing to compare with. */
private fun change(now: Double?, before: Double?): String? {
    if (now == null || before == null || before == 0.0) return null
    val pct = (now - before) / kotlin.math.abs(before) * 100.0
    return (if (pct >= 0) "▲ " else "▼ ") + "%.0f".format(kotlin.math.abs(pct)) + "%"
}

@Composable
private fun StStat(label: String, value: String, change: String?, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(16.dp), color = YtCard, modifier = modifier) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = label, color = YtMuted, fontSize = 12.sp)
            Text(text = value, color = YtText, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            if (change != null) {
                Text(
                    text = "$change vs before",
                    color = if (change.startsWith("▲")) Color(0xFF4CD08A) else Color(0xFFFF6B6B),
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun StChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) YtAccent else YtTrack)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
