package dev.icode.controlplane

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class WrapperClient(
    private val baseUrl: String = "http://127.0.0.1:8787",
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build(),
) {
    private val media = "application/json".toMediaType()

    private fun parseStatus(body: String): WrapperStatus {
        fun field(name: String): String {
            val m = Regex("\"$name\"\\s*:\\s*\"([^\"]*)\"").find(body)
            return m?.groupValues?.get(1) ?: ""
        }
        val allow = Regex("\"allow_fallback\"\\s*:\\s*(true|false)").find(body)?.groupValues?.get(1)?.toBoolean() ?: false
        val lrMatch = Regex("\"last_refusal\"\\s*:\\s*(\\{[^}]*\\}|null)").find(body)?.groupValues?.get(1)
        val lr = if (lrMatch == null || lrMatch == "null") null else {
            val b = lrMatch
            LastRefusal(
                type = Regex("\"type\"\\s*:\\s*\"([^\"]*)\"").find(b)?.groupValues?.get(1) ?: "",
                timestampUtc = Regex("\"timestamp_utc\"\\s*:\\s*\"([^\"]*)\"").find(b)?.groupValues?.get(1) ?: "",
                profile = Regex("\"profile\"\\s*:\\s*\"([^\"]*)\"").find(b)?.groupValues?.get(1) ?: "",
                status = Regex("\"status\"\\s*:\\s*(\\d+)").find(b)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                poolKind = Regex("\"pool_kind\"\\s*:\\s*\"([^\"]*)\"").find(b)?.groupValues?.get(1) ?: "",
                model = Regex("\"model\"\\s*:\\s*\"([^\"]*)\"").find(b)?.groupValues?.get(1) ?: "",
                retryAfter = Regex("\"retry_after\"\\s*:\\s*\"([^\"]*)\"").find(b)?.groupValues?.get(1) ?: "",
                resetHint = Regex("\"reset_hint\"\\s*:\\s*\"([^\"]*)\"").find(b)?.groupValues?.get(1) ?: "",
                requestId = Regex("\"request_id\"\\s*:\\s*\"([^\"]*)\"").find(b)?.groupValues?.get(1) ?: "",
                fallbackAttempted = Regex("\"fallback_attempted\"\\s*:\\s*(true|false)").find(b)?.groupValues?.get(1)?.toBoolean() ?: false,
                message = Regex("\"message\"\\s*:\\s*\"([^\"]*)\"").find(b)?.groupValues?.get(1) ?: "",
            )
        }
        return WrapperStatus(
            activeProfile = field("active_profile"),
            egressMode = field("egress_mode"),
            allowFallback = allow,
            lastRefusal = lr,
        )
    }

    fun status(): WrapperStatus {
        val req = Request.Builder().url("$baseUrl/wrapper/status").get().build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            return parseStatus(body)
        }
    }

    fun switchProfile(name: String): Boolean {
        val body = """{"name":"$name"}""".toRequestBody(media)
        val req = Request.Builder().url("$baseUrl/wrapper/profile").post(body).build()
        client.newCall(req).execute().use { resp -> return resp.isSuccessful }
    }

    fun models(profileBaseUrl: String): Int {
        val url = normalizeProxyUrl(profileBaseUrl, "/v1/models")
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            return Regex("\"id\"").findAll(body).count()
        }
    }
}
