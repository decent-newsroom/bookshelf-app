package eu.decentnewsroom.bookshelf.data.connectivity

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

internal fun publicMediaClientBuilder(isOnline: () -> Boolean): OkHttpClient.Builder =
    OkHttpClient.Builder()
        .followRedirects(false)
        .proxy(Proxy.NO_PROXY)
        .dns { host ->
            if (!isOnline()) throw IOException("Remote media requires an internet connection.")
            Dns.SYSTEM.lookup(host).filter(InetAddress::isPublicMediaAddress).ifEmpty {
                throw UnknownHostException("The media host has no public address.")
            }
        }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain -> fetchPublicMedia(chain, isOnline) }

private fun fetchPublicMedia(chain: Interceptor.Chain, isOnline: () -> Boolean): Response {
    var request = chain.request()
    repeat(MAX_REDIRECTS + 1) {
        if (!isOnline()) throw IOException("Remote media requires an internet connection.")
        if (request.method != "GET" || !request.url.isPublicMediaUrl()) {
            throw IOException("Invalid media URL.")
        }
        val response = chain.proceed(request)
        if (response.code !in REDIRECT_CODES) return response
        val nextUrl = response.header("Location")?.let(request.url::resolve)
        response.close()
        request = request.newBuilder().url(nextUrl ?: throw IOException("Invalid media redirect.")).build()
    }
    throw IOException("Too many media redirects.")
}

internal fun HttpUrl.isPublicMediaUrl(): Boolean {
    if (!isHttps || username.isNotEmpty() || password.isNotEmpty() || fragment != null) return false
    val hostname = host.trimEnd('.')
    if (hostname.contains(':') || hostname.all { it.isDigit() || it == '.' }) {
        // Check literals directly because OkHttp can bypass DNS for them.
        return runCatching { InetAddress.getByName(hostname).isPublicMediaAddress() }.getOrDefault(false)
    }
    return '.' in hostname && !hostname.endsWith(".local") && !hostname.endsWith(".localhost")
}

private fun InetAddress.isPublicMediaAddress(): Boolean {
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
