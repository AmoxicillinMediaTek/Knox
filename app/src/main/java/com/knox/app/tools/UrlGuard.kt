package com.knox.app.tools

import okhttp3.Dns
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException

/** The URL itself is unusable. */
class InvalidUrlException(message: String = "Invalid URL") : Exception(message)

/**
 * The host resolves to (or is) a private, local or reserved address. Extends
 * UnknownHostException so OkHttp treats it as a fatal DNS failure instead of a
 * transient network error, and the message stays accurate.
 */
class BlockedAddressException(message: String = "Blocked address") : UnknownHostException(message)

/**
 * URL validation for web_fetch. String checks give a friendly pre-check, but
 * the real guarantee is [GuardedDns], which filters resolved addresses at
 * connection time (catches decimal/hex IPs and names that point inside).
 */
object UrlGuard {

    private const val MAX_URL_LENGTH = 2_000

    /** Trims, adds https:// when missing, upgrades http:// and validates. */
    fun normalize(raw: String): String {
        val input = raw.trim()
        if (input.isEmpty() || input.length > MAX_URL_LENGTH) throw InvalidUrlException()
        val withScheme = if (input.contains("://")) input else "https://$input"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: throw InvalidUrlException()
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") throw InvalidUrlException()
        if (uri.userInfo != null) throw InvalidUrlException()
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty()) throw InvalidUrlException()

        val upgraded = if (scheme == "http") {
            "https://" + withScheme.substring(withScheme.indexOf("://") + 3)
        } else {
            withScheme
        }
        // Fragments are not sent to the server; drop them to keep requests valid.
        val cleaned = upgraded.substringBefore('#')
        if (cleaned.length > MAX_URL_LENGTH) throw InvalidUrlException()

        if (isBlockedHost(host)) throw BlockedAddressException()
        return cleaned
    }

    /** Friendly pre-check for local host names and blocked IP literals. */
    fun isBlockedHost(host: String): Boolean {
        var value = host.trim().trimEnd('.').lowercase()
        if (value.startsWith("[") && value.endsWith("]") && value.length > 2) {
            value = value.substring(1, value.length - 1)
        }
        if (value == "localhost") return true
        if (value.endsWith(".local") ||
            value.endsWith(".internal") ||
            value.endsWith(".localdomain") ||
            value.endsWith(".lan")
        ) {
            return true
        }
        val literal = parseIpLiteral(value) ?: return false
        return isBlockedAddress(literal)
    }

    fun isBlockedAddress(address: InetAddress): Boolean {
        val bytes = address.address
        return when (bytes.size) {
            4 -> isBlockedIpv4(bytes)
            16 -> isBlockedIpv6(bytes)
            else -> true
        }
    }

    private fun parseIpLiteral(host: String): InetAddress? {
        val numeric = host.isNotEmpty() && host.all { it.isDigit() || it == '.' }
        val ipv6 = host.contains(':')
        if (!numeric && !ipv6) return null
        return runCatching { InetAddress.getByName(host) }.getOrNull()
    }

    private fun isBlockedIpv4(bytes: ByteArray): Boolean {
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        val c = bytes[2].toInt() and 0xFF
        return when {
            a == 0 -> true
            a == 10 -> true
            a == 100 && (b and 0xC0) == 0x40 -> true
            a == 127 -> true
            a == 169 && b == 254 -> true
            a == 172 && (b and 0xF0) == 0x10 -> true
            a == 192 && b == 0 && c == 0 -> true
            a == 192 && b == 168 -> true
            a == 198 && (b and 0xFE) == 0x12 -> true
            a >= 224 -> true
            else -> false
        }
    }

    private fun isBlockedIpv6(bytes: ByteArray): Boolean {
        if (bytes.all { it == 0.toByte() }) return true
        if (bytes.take(15).all { it == 0.toByte() } && bytes[15] == 1.toByte()) return true

        // IPv4-mapped (::ffff:a.b.c.d) and NAT64 (64:ff9b::/96).
        if (bytes.slice(0..9).all { it == 0.toByte() } &&
            bytes[10] == 0xFF.toByte() &&
            bytes[11] == 0xFF.toByte()
        ) {
            return isBlockedIpv4(bytes.copyOfRange(12, 16))
        }
        if (bytes[0] == 0.toByte() &&
            bytes[1] == 0x64.toByte() &&
            bytes[2] == 0xFF.toByte() &&
            bytes[3] == 0x9B.toByte() &&
            bytes.slice(4..11).all { it == 0.toByte() }
        ) {
            return isBlockedIpv4(bytes.copyOfRange(12, 16))
        }

        val first = bytes[0].toInt() and 0xFF
        if ((first and 0xFE) == 0xFC) return true
        if (first == 0xFE && (bytes[1].toInt() and 0xC0) == 0x80) return true
        if (first == 0xFF) return true
        return false
    }
}

/**
 * DNS used only by web_fetch's client. Every resolved address is filtered; a
 * host whose addresses are all blocked is rejected before a socket is opened.
 */
object GuardedDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = Dns.SYSTEM.lookup(hostname)
        val allowed = addresses.filterNot { UrlGuard.isBlockedAddress(it) }
        if (allowed.isEmpty()) throw BlockedAddressException()
        return allowed
    }
}
