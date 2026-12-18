package com.ludwig.metrostart

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

/**
 * Safe URL normalization and redirect handling for authenticated self-hosted integrations
 * (Home Assistant, Immich):
 *  - Public hostnames without a scheme always use https:// and never fall back to cleartext http://.
 *  - Private LAN / Tailscale / .local addresses without a scheme try https:// first and allow http://
 *    fallback on the local network.
 *  - Authenticated requests disable automatic redirect following so credentials (Bearer tokens,
 *    x-api-key) are never forwarded across an https -> http downgrade or to a different host.
 */
object ServerUrl {

    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".internal", ".intranet", ".home.arpa", ".ts.net")

    /** Extracts the host part from a scheme-less or full URL string (strips IPv6 brackets). */
    @JvmStatic
    fun extractHost(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val withScheme = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            "https://$trimmed"
        }
        return runCatching {
            val h = URI(withScheme).host ?: URL(withScheme).host.orEmpty()
            h.removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)
        }.getOrDefault("")
    }

    /** True for loopback, RFC1918 LAN IPs, Tailscale CGNAT (100.64.0.0/10), IPv6 ULA/link-local, and mDNS/.local hosts. */
    @JvmStatic
    fun isPrivateHost(hostRaw: String): Boolean {
        val host = hostRaw.trim().removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "::1" || host == "0:0:0:0:0:0:0:1") return true
        if (LOCAL_SUFFIXES.any { host.endsWith(it) }) return true

        // IPv6 ULA (fc00::/7 -> fc.. or fd..) and link-local (fe80::/10)
        if (host.contains(':')) {
            return host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe8") ||
                host.startsWith("fe9") || host.startsWith("fea") || host.startsWith("feb")
        }

        // IPv4 literal check
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { it.isNotEmpty() && it.all(Char::isDigit) }) {
            val o0 = parts[0].toIntOrNull() ?: return false
            val o1 = parts[1].toIntOrNull() ?: return false
            if (o0 == 10 || o0 == 127) return true
            if (o0 == 192 && o1 == 168) return true
            if (o0 == 169 && o1 == 254) return true
            if (o0 == 172 && o1 in 16..31) return true
            if (o0 == 100 && o1 in 64..127) return true // Tailscale / Carrier-Grade NAT
            return false
        }

        // Single-label LAN hostnames (e.g. "homeassistant:8123", "nas:2283") have no dot
        return !host.contains('.')
    }

    /** Cleans a user-entered base URL, defaulting public domains to https:// and LAN addresses with non-TLS ports to http:// only when appropriate. */
    @JvmStatic
    fun normalizeSaved(raw: String, stripApiSuffix: Boolean = false): String {
        var u = raw.trim().trimEnd('/')
        if (stripApiSuffix && u.endsWith("/api", ignoreCase = true)) {
            u = u.substring(0, u.length - 4).trimEnd('/')
        }
        if (u.isEmpty()) return ""
        if (u.startsWith("http://", true) || u.startsWith("https://", true)) return u
        val host = extractHost(u)
        return if (isPrivateHost(host)) "http://$u" else "https://$u"
    }

    /**
     * Candidate base URLs to try for a stored address:
     *  - Explicit http:// or https:// -> tried as-is (no silent scheme downgrade!).
     *  - Scheme-less public domain -> https:// only (never falls back to cleartext http://).
     *  - Scheme-less private/LAN host -> https:// first, then http:// on LAN.
     */
    @JvmStatic
    fun candidates(raw: String, stripApiSuffix: Boolean = false): List<String> {
        var u = raw.trim().trimEnd('/')
        if (stripApiSuffix && u.endsWith("/api", ignoreCase = true)) {
            u = u.substring(0, u.length - 4).trimEnd('/')
        }
        if (u.isEmpty()) return emptyList()
        if (u.startsWith("http://", true) || u.startsWith("https://", true)) return listOf(u)
        val host = extractHost(u)
        return if (isPrivateHost(host)) listOf("https://$u", "http://$u") else listOf("https://$u")
    }

    /** Validates a redirect target: resolves relative URLs, blocks https -> http downgrades, and checks same-host for auth headers. */
    @JvmStatic
    fun resolveRedirect(fromUrl: String, location: String, requireSameHost: Boolean): String {
        val base = URL(fromUrl)
        val target = URL(base, location)
        val fromHttps = base.protocol.equals("https", ignoreCase = true)
        val toHttps = target.protocol.equals("https", ignoreCase = true)
        if (fromHttps && !toHttps) {
            throw SecurityException("Refused insecure redirect from HTTPS to HTTP")
        }
        if (!toHttps && !target.protocol.equals("http", ignoreCase = true)) {
            throw SecurityException("Unsupported redirect scheme: ${target.protocol}")
        }
        if (requireSameHost && !base.host.equals(target.host, ignoreCase = true)) {
            throw SecurityException("Refused cross-host authenticated redirect to ${target.host}")
        }
        return target.toString()
    }

    /** Opens an authenticated connection that follows same-host, non-downgrading redirects only (only for GET/HEAD). */
    @JvmStatic
    fun executeAuth(
        url: String,
        method: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        headers: Map<String, String>,
        body: ByteArray? = null,
    ): Pair<Int, ByteArray?> {
        var currentUrl = url
        var currentMethod = method
        var currentBody = body
        for (hop in 0..3) {
            val con = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                requestMethod = currentMethod
                for ((k, v) in headers) setRequestProperty(k, v)
            }
            try {
                if (currentBody != null) {
                    con.doOutput = true
                    con.outputStream.use { it.write(currentBody) }
                }
                val code = con.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = con.getHeaderField("Location") ?: return code to null
                    currentUrl = resolveRedirect(currentUrl, loc, requireSameHost = true)
                    if (code == 303 || ((code == 301 || code == 302) && currentMethod == "POST")) {
                        currentMethod = "GET"
                        currentBody = null
                    }
                    continue
                }
                val bytes = if (code in 200..299) {
                    con.inputStream.use { it.readBytes() }
                } else {
                    null
                }
                return code to bytes
            } finally {
                con.disconnect()
            }
        }
        throw IllegalStateException("too many redirects")
    }
}
