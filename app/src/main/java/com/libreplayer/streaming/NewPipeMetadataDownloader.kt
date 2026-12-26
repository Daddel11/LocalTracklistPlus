package com.libreplayer.streaming

import com.libreplayer.data.radio.RadioDns
import com.libreplayer.data.radio.RadioUrlPolicy
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response

internal class ExtractionCalls {
    private var cancelled = false
    private var call: Call? = null

    @Synchronized fun register(value: Call) {
        if (cancelled) throw IOException("Extraction cancelled")
        call = value
    }

    @Synchronized fun clear(value: Call) {
        if (call === value) call = null
    }

    @Synchronized fun cancel() {
        cancelled = true
        call?.cancel()
    }
}

internal val extractionCalls = ThreadLocal<ExtractionCalls>()

internal class NewPipeMetadataDownloader : Downloader() {
    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY).dns(RadioDns())
        .followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS).build()

    override fun execute(request: Request): Response {
        var url = RadioUrlPolicy.requireHttpsUrl(request.url())
        var method = request.httpMethod().uppercase()
        if (method !in setOf("GET", "HEAD", "POST")) throw IOException("Unsupported method")
        var body = request.dataToSend()
        if ((body?.size ?: 0) > MAX_BYTES) throw IOException("Request too large")
        var headers = request.headers().filterKeys { !it.equals("Host", true) && !it.equals("Content-Length", true) }
        repeat(6) { hop ->
            val builder = okhttp3.Request.Builder().url(url)
            headers.forEach { (name, values) -> values.forEach { builder.addHeader(name, it) } }
            val outgoing = builder.method(method, if (method == "POST") (body ?: byteArrayOf()).toRequestBody() else null).build()
            val call = client.newCall(outgoing)
            val calls = extractionCalls.get()
            calls?.register(call)
            try {
                call.execute().use { response ->
                    if (response.code in setOf(301, 302, 303, 307, 308)) {
                        if (hop == 5) throw IOException("Too many redirects")
                        val next = response.header("Location")?.let { url.resolve(it) }
                            ?: throw IOException("Invalid redirect")
                        RadioUrlPolicy.requireHttpsUrl(next.toString())
                        if (url.host != next.host || url.port != next.port || url.scheme != next.scheme) {
                            if (method == "POST" && response.code in setOf(307, 308)) throw IOException("Cross-origin POST redirect")
                            headers = headers.filterKeys { it.lowercase() in SAFE_REDIRECT_HEADERS }
                        }
                        if (response.code == 303 || (method == "POST" && response.code in setOf(301, 302))) {
                            method = "GET"
                            body = null
                            headers = headers.filterKeys { !it.equals("Content-Type", true) }
                        }
                        url = next
                    } else {
                        val responseBody = response.body
                        if (responseBody != null && responseBody.contentLength() > MAX_BYTES) throw IOException("Metadata response too large")
                        val source = responseBody?.source()
                        val buffer = okio.Buffer()
                        if (source != null) {
                            while (true) {
                                val read = source.read(buffer, minOf(8192L, MAX_BYTES + 1L - buffer.size))
                                if (read == -1L) break
                                if (buffer.size > MAX_BYTES) throw IOException("Metadata response too large")
                            }
                        }
                        val charset = responseBody?.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                        return Response(response.code, response.message, response.headers.toMultimap(), buffer.readString(charset), url.toString())
                    }
                }
            } finally {
                calls?.clear(call)
            }
        }
        throw IOException("Too many redirects")
    }

    private companion object {
        const val MAX_BYTES = 4 * 1024 * 1024
        val SAFE_REDIRECT_HEADERS = setOf("accept", "accept-language", "user-agent", "range")
    }
}
