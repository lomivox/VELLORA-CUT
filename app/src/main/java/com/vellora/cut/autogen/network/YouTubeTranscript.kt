package com.vellora.cut.autogen.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One caption line and the second at which it is spoken. */
class CaptionLine(val startSec: Int, val text: String)

/** The captions of one video. [auto] is true for YouTube's own speech-to-text (it can contain mistakes). */
class CaptionTrack(val language: String, val auto: Boolean, val lines: List<CaptionLine>) {
    /** "[1:23] text" per line. */
    fun timed(): String = lines.joinToString("\n") { "[${it.startSec / 60}:${"%02d".format(it.startSec % 60)}] ${it.text}" }

    /** The spoken words only, in one paragraph. */
    fun plain(): String = lines.joinToString(" ") { it.text }
}

sealed class CaptionResult {
    class Ok(val track: CaptionTrack) : CaptionResult()
    /** The video exists but has no captions (or none we can read). */
    object NoCaptions : CaptionResult()
    class Failed(val message: String) : CaptionResult()
}

/**
 * Best-effort reader of a public video's captions (what is actually SAID in it): used by the Captions screen (paste
 * any link) and to give the AI better context for titles and descriptions. It uses the same captions YouTube serves
 * to its own players, from the PHONE's own connection (not from the backend, whose cloud IPs YouTube mostly blocks).
 *
 * It is not an official API and can stop working at any time. Every failure is reported as a result (never thrown), and
 * after a few failures in a row it pauses for a few minutes so the app never waits on a blocked connection again and again.
 */
object YouTubeTranscript {
    private const val PLAYER_URL =
        "https://www.youtube.com/youtubei/v1/player?key=AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w&prettyPrint=false"
    /** Give up on more client profiles after this long, so one video never keeps the app waiting. */
    private const val MAX_TOTAL_MS = 15_000L

    /** The app profiles YouTube answers for (tried in order); several because YouTube retires old versions without notice. */
    private class Client(val name: String, val num: String, val ua: String, val ctx: () -> JSONObject)

    private val CLIENTS = listOf(
        Client("ANDROID", "3", "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip") {
            JSONObject().put("clientName", "ANDROID").put("clientVersion", "21.26.364")
                .put("androidSdkVersion", 30).put("osName", "Android").put("osVersion", "11")
        },
        Client(
            "ANDROID_VR", "28",
            "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        ) {
            JSONObject().put("clientName", "ANDROID_VR").put("clientVersion", "1.65.10")
                .put("deviceMake", "Oculus").put("deviceModel", "Quest 3")
                .put("androidSdkVersion", 32).put("osName", "Android").put("osVersion", "12L")
        },
        Client("IOS", "5", "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)") {
            JSONObject().put("clientName", "IOS").put("clientVersion", "21.26.4")
                .put("deviceMake", "Apple").put("deviceModel", "iPhone16,2")
                .put("osName", "iPhone").put("osVersion", "18.3.2.22D82")
        },
        Client("ANDROID_21.02", "3", "com.google.android.youtube/21.02.35 (Linux; U; Android 11) gzip") {
            JSONObject().put("clientName", "ANDROID").put("clientVersion", "21.02.35")
                .put("androidSdkVersion", 30).put("osName", "Android").put("osVersion", "11")
        }
    )
    private val PREFERRED_LANGS = listOf("ur", "hi", "en")
    private val ID_REGEX = Regex("(?:v=|youtu\\.be/|shorts/|embed/|live/)([A-Za-z0-9_-]{11})")

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()

    /** video id -> captions (null value means "this video has no captions"). */
    private val cache = HashMap<String, CaptionTrack?>()
    @Volatile private var failures = 0
    @Volatile private var pausedUntil = 0L

    /** The 11-character video id from any YouTube link (watch, youtu.be, shorts, live, embed) or a bare id; null if none. */
    fun videoIdFrom(input: String): String? {
        val t = input.trim()
        if (Regex("^[A-Za-z0-9_-]{11}$").matches(t)) return t
        return ID_REGEX.find(t)?.groupValues?.get(1)
    }

    /** Full result for one video (used by the Captions screen). */
    suspend fun load(videoId: String): CaptionResult = withContext(Dispatchers.IO) {
        val known = synchronized(cache) { if (cache.containsKey(videoId)) cache[videoId] else null }
        if (known != null) return@withContext CaptionResult.Ok(known)
        val knownNone = synchronized(cache) { cache.containsKey(videoId) && cache[videoId] == null }
        if (knownNone) return@withContext CaptionResult.NoCaptions
        if (System.currentTimeMillis() < pausedUntil) {
            return@withContext CaptionResult.Failed("YouTube is not answering from this connection right now — try again in a few minutes")
        }
        try {
            val track = download(videoId)
            failures = 0
            synchronized(cache) { cache[videoId] = track }
            if (track == null) CaptionResult.NoCaptions else CaptionResult.Ok(track)
        } catch (e: Exception) {
            failures++
            if (failures >= 3) {
                pausedUntil = System.currentTimeMillis() + 5 * 60_000L
                failures = 0
            }
            val msg = if (e is IOException && e.message?.contains("playability") == true) {
                "YouTube would not show this video's captions (private, age-restricted or blocked)"
            } else if (e is java.net.UnknownHostException || e is java.net.SocketTimeoutException ||
                e.message?.contains("Unable to resolve host", ignoreCase = true) == true ||
                e.message?.contains("timeout", ignoreCase = true) == true
            ) {
                "No internet connection"
            } else {
                "Could not read the captions (${e.message ?: e.javaClass.simpleName})"
            }
            CaptionResult.Failed(msg)
        }
    }

    /** Just the spoken text of [videoId] (sound tags removed, at most [maxChars] long), or null. For AI prompts. */
    suspend fun fetch(videoId: String, maxChars: Int = 1500): String? =
        when (val r = load(videoId)) {
            is CaptionResult.Ok -> r.track.plain().take(maxChars).takeIf { it.isNotBlank() }
            else -> null
        }

    /** Returns null when the video has no captions; throws on network / blocking problems. */
    private fun download(videoId: String): CaptionTrack? {
        val errors = ArrayList<String>()
        var noCaptionsSeen = 0
        val started = System.currentTimeMillis()
        for (c in CLIENTS) {
            if (System.currentTimeMillis() - started > MAX_TOTAL_MS) break
            try {
                val client = c.ctx().put("hl", "en").put("gl", "US")
                val body = JSONObject()
                    .put("videoId", videoId)
                    .put("contentCheckOk", true)
                    .put("racyCheckOk", true)
                    .put("context", JSONObject().put("client", client))
                    .toString().toRequestBody("application/json".toMediaType())
                val req = Request.Builder().url(PLAYER_URL)
                    .header("User-Agent", c.ua)
                    .header("X-YouTube-Client-Name", c.num)
                    .header("X-YouTube-Client-Version", client.optString("clientVersion"))
                    .post(body).build()
                val player = http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) {
                        errors.add("${c.name} HTTP ${r.code}")
                        return@use null
                    }
                    JSONObject(r.body?.string().orEmpty())
                } ?: continue

                val status = player.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
                if (status.isNotEmpty() && status != "OK") {
                    errors.add("${c.name} playability $status")
                    continue
                }
                val tracks = player.optJSONObject("captions")
                    ?.optJSONObject("playerCaptionsTracklistRenderer")
                    ?.optJSONArray("captionTracks")
                val list = if (tracks == null) emptyList() else (0 until tracks.length()).mapNotNull { tracks.optJSONObject(it) }
                if (list.isEmpty()) {
                    noCaptionsSeen++
                    if (noCaptionsSeen >= 2) return null // two profiles agree: this video has no captions
                    continue
                }
                var picked: JSONObject? = null
                search@ for (manual in listOf(true, false)) {
                    for (lang in PREFERRED_LANGS) {
                        val hit = list.firstOrNull {
                            (it.optString("kind") != "asr") == manual && it.optString("languageCode").startsWith(lang)
                        }
                        if (hit != null) {
                            picked = hit
                            break@search
                        }
                    }
                }
                val chosen = picked ?: list.first()
                val lines = readCaptionLines(chosen.optString("baseUrl"), c.ua)
                if (lines.isEmpty()) {
                    errors.add("${c.name} empty captions")
                    continue
                }
                return CaptionTrack(
                    language = chosen.optString("languageCode"),
                    auto = chosen.optString("kind") == "asr",
                    lines = lines
                )
            } catch (e: Exception) {
                errors.add("${c.name}: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        if (noCaptionsSeen > 0 && errors.isEmpty()) return null
        throw IOException(errors.joinToString(" | ").ifBlank { "no answer from YouTube" })
    }

    /** Downloads one caption track: JSON first, and the older XML formats if the JSON comes back empty. */
    private fun readCaptionLines(baseUrl: String, ua: String): List<CaptionLine> {
        if (baseUrl.isBlank()) return emptyList()
        fun get(url: String): String =
            http.newCall(Request.Builder().url(url).header("User-Agent", ua).header("Accept-Language", "en-US,en;q=0.9").build())
                .execute().use { r -> if (r.isSuccessful) r.body?.string().orEmpty() else "" }

        val out = ArrayList<CaptionLine>()
        val noFmt = baseUrl.replace(Regex("&fmt=[^&]*"), "")
        val json = get("$noFmt&fmt=json3")
        if (json.trim().startsWith("{")) {
            try {
                val events = JSONObject(json).optJSONArray("events")
                if (events != null) {
                    for (i in 0 until events.length()) {
                        val ev = events.optJSONObject(i) ?: continue
                        val segs = ev.optJSONArray("segs") ?: continue
                        val sb = StringBuilder()
                        for (j in 0 until segs.length()) sb.append(segs.optJSONObject(j)?.optString("utf8").orEmpty())
                        val text = clean(sb.toString())
                        if (text.isNotEmpty()) out.add(CaptionLine((ev.optLong("tStartMs") / 1000L).toInt(), text))
                    }
                }
            } catch (e: Exception) {
                out.clear()
            }
        }
        if (out.isNotEmpty()) return out

        val xml = get(noFmt)
        val re = Regex("<text[^>]*?start=\"([\\d.]+)\"[^>]*>([\\s\\S]*?)</text>|<p[^>]*?\\bt=\"(\\d+)\"[^>]*>([\\s\\S]*?)</p>")
        for (m in re.findAll(xml)) {
            val sec = m.groups[1]?.value?.toDoubleOrNull() ?: ((m.groups[3]?.value?.toLongOrNull() ?: 0L) / 1000.0)
            val raw = m.groups[2]?.value ?: m.groups[4]?.value.orEmpty()
            val text = clean(decodeEntities(raw))
            if (text.isNotEmpty()) out.add(CaptionLine(sec.toInt(), text))
        }
        return out
    }

    private fun decodeEntities(s: String): String =
        s.replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'")
            .replace(Regex("&#x([0-9a-fA-F]+);")) { String(Character.toChars(it.groupValues[1].toInt(16))) }
            .replace(Regex("&#(\\d+);")) { String(Character.toChars(it.groupValues[1].toInt())) }

    /** Removes sound tags such as [applause] and extra spaces. */
    private fun clean(s: String): String =
        s.replace(Regex("\\[[^\\]]*\\]"), " ").replace(Regex("\\s+"), " ").trim()
}
