package com.vellora.cut.autogen.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** One answer of the YouTube Analytics API: column names and rows (every value as text). */
class AnalyticsTable(val headers: List<String>, val rows: List<List<String>>) {
    /** Each row as column name -> value. */
    fun asMaps(): List<Map<String, String>> = rows.map { row -> headers.zip(row).toMap() }
}

/**
 * The channel's own YouTube Studio numbers (views over time, watch time, subscribers, traffic sources, impressions and
 * click-through rate) from the YouTube Analytics API. It needs the "yt-analytics.readonly" permission, so a channel
 * connected before that permission was added must be removed and connected again once, and the "YouTube Analytics API"
 * must be switched on in the Google Cloud project that owns the app's OAuth client.
 */
object YouTubeAnalytics {
    private const val REPORTS = "https://youtubeanalytics.googleapis.com/v2/reports"
    private const val DATA_API = "https://www.googleapis.com/youtube/v3"

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun describe(code: Int, body: String): String {
        val err = try { JSONObject(body).optJSONObject("error") } catch (e: Exception) { null }
        val msg = err?.optString("message").orEmpty()
        val reason = err?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason").orEmpty()
        return when {
            code == 401 -> "Login expired — remove the channel in Settings and connect it again"
            body.contains("SERVICE_DISABLED") || body.contains("accessNotConfigured") || msg.contains("has not been used in project", true) ->
                "The \"YouTube Analytics API\" is switched off in your Google Cloud project — enable it there, then try again"
            body.contains("ACCESS_TOKEN_SCOPE_INSUFFICIENT") || reason.equals("insufficientPermissions", true) ||
                msg.contains("insufficient", true) ->
                "Studio permission missing — remove this channel in Settings and connect it again (a new permission was added)"
            code == 429 || reason.contains("quota", true) || reason.contains("rateLimit", true) ->
                "YouTube Analytics limit reached — try again in a while"
            else -> "YouTube Analytics error $code" + (if (msg.isNotBlank()) ": $msg" else "")
        }
    }

    /**
     * One report for the signed-in channel. [start] and [end] are yyyy-MM-dd. Example: metrics "views,likes",
     * dimensions "day", sort "day".
     */
    suspend fun query(
        token: String,
        start: String,
        end: String,
        metrics: String,
        dimensions: String? = null,
        sort: String? = null,
        maxResults: Int? = null
    ): YtResult<AnalyticsTable> = withContext(Dispatchers.IO) {
        try {
            val url = StringBuilder("$REPORTS?ids=${enc("channel==MINE")}&startDate=$start&endDate=$end&metrics=${enc(metrics)}")
            if (dimensions != null) url.append("&dimensions=${enc(dimensions)}")
            if (sort != null) url.append("&sort=${enc(sort)}")
            if (maxResults != null) url.append("&maxResults=$maxResults")
            val req = Request.Builder().url(url.toString()).addHeader("Authorization", "Bearer $token").build()
            http.newCall(req).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) return@withContext YtResult.Fail(describe(r.code, body))
                val json = JSONObject(body)
                val heads = json.optJSONArray("columnHeaders")
                val names = ArrayList<String>()
                if (heads != null) for (i in 0 until heads.length()) names.add(heads.optJSONObject(i)?.optString("name").orEmpty())
                val rows = ArrayList<List<String>>()
                val arr = json.optJSONArray("rows")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val row = arr.optJSONArray(i) ?: continue
                        rows.add((0 until row.length()).map { row.opt(it)?.toString().orEmpty() })
                    }
                }
                YtResult.Ok(AnalyticsTable(names, rows))
            }
        } catch (e: java.io.IOException) {
            YtResult.Fail("No internet connection")
        } catch (e: Exception) {
            YtResult.Fail(e.message ?: "Could not read the Analytics numbers")
        }
    }

    /** Video id -> title for the given ids (the Analytics API only returns ids). Missing ids are simply absent. */
    suspend fun titles(token: String, ids: List<String>): Map<String, String> = withContext(Dispatchers.IO) {
        val out = HashMap<String, String>()
        try {
            ids.distinct().chunked(50).forEach { chunk ->
                val req = Request.Builder()
                    .url("$DATA_API/videos?part=snippet&id=${chunk.joinToString(",")}")
                    .addHeader("Authorization", "Bearer $token")
                    .build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@use
                    val items = JSONObject(r.body?.string().orEmpty()).optJSONArray("items") ?: return@use
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        out[item.optString("id")] = item.optJSONObject("snippet")?.optString("title").orEmpty()
                    }
                }
            }
        } catch (e: Exception) {
            // titles are a nicety: the screen falls back to the video id
        }
        out
    }
}
