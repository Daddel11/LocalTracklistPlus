package com.libreplayer.data.podcast

import com.libreplayer.data.radio.RadioDns
import com.libreplayer.data.radio.RadioUrlPolicy
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

object PodcastStreamPolicy {
    fun isAllowed(value: String): Boolean = RadioUrlPolicy.isSafePublicHttps(value)

    fun createPlaybackClient(): OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY).dns(RadioDns()).followRedirects(false).followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            var request = chain.request().newBuilder().removeHeader("Authorization").removeHeader("Proxy-Authorization").removeHeader("Cookie").build()
            var redirects = 0
            while (true) {
                if (!isAllowed(request.url.toString())) throw IOException("Podcast stream URL is not permitted")
                val response = chain.proceed(request)
                if (response.code !in setOf(301, 302, 303, 307, 308)) {
                    val type = response.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                    if (response.isSuccessful && type !in setOf("audio/mpeg", "audio/mp4", "audio/aac", "audio/x-m4a", "audio/ogg", "application/ogg", "application/octet-stream")) {
                        response.close()
                        throw IOException("Unsupported podcast stream content type")
                    }
                    return@addInterceptor response
                }
                val location = response.header("Location")
                val authority = when {
                    location == null -> null
                    location.startsWith("//") -> location.removePrefix("//")
                    "://" in location -> location.substringAfter("://")
                    else -> null
                }?.substringBefore('/')?.substringBefore('?')?.substringBefore('#')
                val target = location?.let { request.url.resolve(it) }
                response.close()
                if (location == null || target == null || location.any { it <= ' ' || it == '\\' } || authority?.contains('@') == true || redirects++ >= 5 || !isAllowed(target.toString())) throw IOException("Podcast redirect is not permitted")
                val builder = request.newBuilder().url(target)
                if (request.url.host != target.host || request.url.port != target.port || request.url.scheme != target.scheme) {
                    request.headers.names().filterNot { it.equals("Range", true) || it.equals("Accept", true) || it.equals("User-Agent", true) }
                        .forEach { builder.removeHeader(it) }
                }
                request = builder.build()
            }
            @Suppress("UNREACHABLE_CODE")
            throw IOException("Podcast redirect failed")
        }.build()
}
