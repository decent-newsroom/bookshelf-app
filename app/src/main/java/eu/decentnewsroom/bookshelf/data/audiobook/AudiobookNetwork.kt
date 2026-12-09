package eu.decentnewsroom.bookshelf.data.audiobook

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

@UnstableApi
internal fun audiobookNetwork(isOnline: () -> Boolean): DataSource.Factory = OkHttpDataSource.Factory(
    OkHttpClient.Builder()
        .followRedirects(false)
        .proxy(Proxy.NO_PROXY)
        .dns { host ->
            if (!isOnline()) throw IOException("Audiobook audio requires an internet connection.")
            Dns.SYSTEM.lookup(host).filter(InetAddress::isPublicAudioAddress).ifEmpty {
                throw UnknownHostException("The audiobook host has no public address.")
            }
        }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain -> fetchAudio(chain, isOnline) }
        .build(),
)

private fun fetchAudio(chain: Interceptor.Chain, isOnline: () -> Boolean): Response {
    var request = chain.request()
    repeat(MAX_REDIRECTS + 1) {
        if (!isOnline()) throw IOException("Audiobook audio requires an internet connection.")
        if (request.method != "GET" || !request.url.isPublicAudioUrl()) {
            throw IOException("Invalid audiobook audio URL.")
        }
        val response = chain.proceed(request)
        if (response.code in REDIRECT_CODES) {
            val nextUrl = response.header("Location")?.let(request.url::resolve)
            response.close()
            request = request.newBuilder().url(nextUrl ?: throw IOException("Invalid audio redirect.")).build()
        } else {
            val contentType = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
            if (response.isSuccessful && (contentType?.startsWith("text/") == true || contentType in NON_AUDIO_TYPES)) {
                response.close()
                throw IOException("The download did not return an audio file.")
            }
            return response
        }
    }
    throw IOException("Too many audio redirects.")
}

internal fun HttpUrl.isPublicAudioUrl(): Boolean {
    if (!isHttps || username.isNotEmpty() || password.isNotEmpty() || fragment != null) return false
    val hostname = host.trimEnd('.')
    if (hostname.contains(':') || hostname.all { it.isDigit() || it == '.' }) {
        // Check literals directly because OkHttp can bypass DNS for them.
        return runCatching { InetAddress.getByName(hostname).isPublicAudioAddress() }.getOrDefault(false)
    }
    return '.' in hostname && !hostname.endsWith(".local") && !hostname.endsWith(".localhost")
}

internal fun InetAddress.isPublicAudioAddress(): Boolean {
    if (isAnyLocalAddress || isLoopbackAddress || isLinkLocalAddress || isSiteLocalAddress || isMulticastAddress) {
        return false
    }
    val first = address[0].toInt() and 0xff
    val second = address[1].toInt() and 0xff
    if (address.size == 4) {
        return first != 0 && first != 127 && first < 224 &&
            !(first == 100 && second in 64..127) && !(first == 198 && second in 18..19)
    }
    // Global unicast IPv6. This also excludes IPv4-compatible addresses and unique-local space.
    return first in 0x20..0x3f
}

private const val MAX_REDIRECTS = 5
private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
private val NON_AUDIO_TYPES = setOf("application/json", "application/xml", "application/vnd.apple.mpegurl", "application/x-mpegurl")
