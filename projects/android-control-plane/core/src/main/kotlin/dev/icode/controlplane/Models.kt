package dev.icode.controlplane


enum class EgressMode { DIRECT, HTTP_PROXY, SOCKS5 }

data class Profile(
    val name: String,
    val baseUrl: String,
    val authEnv: String = "",
    val egressMode: EgressMode = EgressMode.DIRECT,
    val proxyUrl: String = "",
    val workspaceRoot: String = "",
    val allowFallback: Boolean = false,
)

data class LastRefusal(
    val type: String = "",
    val timestampUtc: String = "",
    val profile: String = "",
    val status: Int = 0,
    val poolKind: String = "",
    val model: String = "",
    val retryAfter: String = "",
    val resetHint: String = "",
    val requestId: String = "",
    val fallbackAttempted: Boolean = false,
    val message: String = "",
)

data class WrapperStatus(
    val activeProfile: String = "",
    val egressMode: String = "",
    val allowFallback: Boolean = false,
    val lastRefusal: LastRefusal? = null,
)

/**
 * Normalize overlapping /v1 prefixes (mirrors wrapper.py _proxy).
 */
fun normalizeProxyUrl(baseUrl: String, path: String): String {
    val base = baseUrl.trimEnd('/')
    var p = if (path.isBlank()) "/" else path
    if (base.endsWith("/v1") && (p == "/v1" || p.startsWith("/v1/"))) {
        p = p.removePrefix("/v1").ifBlank { "/" }
    }
    return base + p
}
