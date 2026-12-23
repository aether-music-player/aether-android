package io.github.aethermusic.android.session

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class InvalidAddressException(message: String) : Exception(message)

/** Turns what the user typed into the server's base URL. No scheme means http, as on most home networks. */
fun normalizeServerAddress(address: String): String {
    val text = address.trim()
    val hasHttp = text.startsWith("http://", true) || text.startsWith("https://", true)
    val url = when {
        hasHttp -> text.toHttpUrlOrNull()
        Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE).containsMatchIn(text) -> null
        else -> "http://$text".toHttpUrlOrNull()
    } ?: throw InvalidAddressException("Enter an address like http://aether.local:8075")
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
        throw InvalidAddressException("Leave the username and password out of the address")
    }
    return url.base()
}

/** Where a server that moved from http to https wants us, or null for any other redirect. */
fun httpsUpgrade(from: String, location: String?): String? {
    val source = from.toHttpUrlOrNull() ?: return null
    val target = location?.let { source.resolve(it) } ?: return null
    if (source.isHttps || !target.isHttps || source.host != target.host) return null
    return source.newBuilder().scheme("https").port(target.port).build().base()
}

private fun HttpUrl.base(): String =
    newBuilder().query(null).fragment(null).build().toString().trimEnd('/')
