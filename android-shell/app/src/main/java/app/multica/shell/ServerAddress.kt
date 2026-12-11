package app.multica.shell

import java.net.URI
import java.util.Locale

internal data class HttpsOrigin(val host: String, val port: Int) {
    val authority: String get() = if (port == 443) host else "$host:$port"
    override fun toString(): String = "https://$authority"
}

internal data class ServerAddress(val url: String, val origin: HttpsOrigin) {
    companion object {
        fun parse(value: String): ServerAddress? {
            val uri = parseHttps(value.trim()) ?: return null
            if (uri.rawQuery != null || uri.rawFragment != null) return null
            val origin = originOf(uri)
            val path = uri.normalize().rawPath.ifEmpty { "/" }
            return ServerAddress(URI.create("$origin$path").toASCIIString(), origin)
        }

        fun originOf(value: String?): HttpsOrigin? = value?.let(::parseHttps)?.let(::originOf)

        private fun originOf(uri: URI) = HttpsOrigin(
            uri.host.lowercase(Locale.ROOT), if (uri.port == -1) 443 else uri.port
        )

        private fun parseHttps(value: String): URI? {
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.host == null ||
                uri.rawUserInfo != null || uri.rawAuthority.endsWith(':') ||
                '%' in uri.host || (uri.port != -1 && uri.port !in 1..65535)
            ) return null
            return uri
        }
    }
}
