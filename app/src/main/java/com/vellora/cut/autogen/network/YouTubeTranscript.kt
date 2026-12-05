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
        "https://www.youtube.com/youtubei/v1/player?key=AIzaSyA8eiZmM1FaDVjRy-df2KTyQ_vz_yYM39w"
    private const val CLIENT_VERSION = "20.10.38"
    private const val USER_AGENT = "com.google.android.youtube/$CLIENT_VERSION (Linux; U; Android 14) gzip"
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
            val msg = if (e is IOException && e.message?.startsWith("playability") == true) {
                "YouTube would not show this video's captions (private, age-restricted or blocked)"
            } else if (e is java.net.UnknownHostException || e is java.net.SocketTimeoutException) {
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
        val body = JSONObject()
            .put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject().put("clientName", "ANDROID").put("clientVersion", CLIENT_VERSION).put("hl", "en")
                )
            )
            .put("videoId", videoId)
            .toString().toRequestBody("application/json".toMediaType())
        val playerReq = Request.Builder().url(PLAYER_URL).header("User-Agent", USER_AGENT).post(body).build()
        val player = http.newCall(playerReq).execute().use { r ->
            if (!r.isSuccessful) throw IOException("player ${r.code}")
            JSONObject(r.body?.string().orEmpty())
        }
        val status = player.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
        if (status.isNotEmpty() && status != "OK") throw IOException("playability $status")

        val tracks = player.optJSONObject("captions")
            ?.optJSONObject("playerCaptionsTracklistRenderer")
            ?.optJSONArray("captionTracks")
            ?: return null
        val list = (0 until tracks.length()).mapNotNull { tracks.optJSONObject(it) }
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
        val chosen = picked ?: list.firstOrNull() ?: return null
        val baseUrl = chosen.optString("baseUrl")
        if (baseUrl.isBlank()) return null

        val captionReq = Request.Builder()
            .url(baseUrl.replace("&fmt=srv3", "") + "&fmt=json3")
            .header("User-Agent", USER_AGENT)
            .build()
        val raw = http.newCall(captionReq).execute().use { r ->
            if (!r.isSuccessful) throw IOException("captions ${r.code}")
            r.body?.string().orEmpty()
        }
        if (raw.isBlank()) throw IOException("empty captions")
        val events = JSONObject(raw).optJSONArray("events") ?: return null
        val out = ArrayList<CaptionLine>()
        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            val segs = ev.optJSONArray("segs") ?: continue
            val sb = StringBuilder()
            for (j in 0 until segs.length()) sb.append(segs.optJSONObject(j)?.optString("utf8").orEmpty())
            val text = sb.toString()
                .replace(Regex("\\[[^\\]]*\\]"), " ") // [applause], [laughter] ...
                .replace(Regex("\\s+"), " ")
                .trim()
            if (text.isNotEmpty()) out.add(CaptionLine((ev.optLong("tStartMs") / 1000L).toInt(), text))
        }
        if (out.isEmpty()) return null
        return CaptionTrack(
            language = chosen.optString("languageCode"),
            auto = chosen.optString("kind") == "asr",
            lines = out
        )
    }
}
