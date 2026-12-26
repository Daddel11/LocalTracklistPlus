package com.libreplayer.data.podcast

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.libreplayer.data.radio.RadioNetwork
import com.libreplayer.data.radio.RadioUrlPolicy
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okio.Buffer

object PodcastArtwork {
    private const val MAX_BYTES = 1024L * 1024
    private val client = RadioNetwork.createClient().newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
    private val permits = Semaphore(4)
    private val cache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    suspend fun load(url: String): Bitmap? {
        cache.get(url)?.let { return it }
        try { RadioUrlPolicy.requirePublicHttps(url) } catch (_: Exception) { return null }
        return permits.withPermit {
            cache.get(url)?.let { return@withPermit it }
            val bytes = fetch(url) ?: return@withPermit null
            withContext(Dispatchers.IO) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth !in 1..8192 || bounds.outHeight !in 1..8192 ||
                    bounds.outWidth.toLong() * bounds.outHeight > 16_777_216) return@withContext null
                var sample = 1
                while (bounds.outWidth / sample > 128 || bounds.outHeight / sample > 128) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.also { cache.put(url, it) }
            }
        }
    }

    private suspend fun fetch(url: String): ByteArray? = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resume(null) }
            override fun onResponse(call: Call, response: Response) {
                val bytes = try {
                    response.use {
                        val type = it.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                        val body = it.body
                        if (!it.isSuccessful || type !in setOf("image/jpeg", "image/png", "image/webp") ||
                            body == null || body.contentLength() > MAX_BYTES) return@use null
                        val buffer = Buffer()
                        while (true) {
                            val count = body.source().read(buffer, minOf(8192L, MAX_BYTES + 1 - buffer.size))
                            if (count == -1L) break
                            if (buffer.size > MAX_BYTES) return@use null
                        }
                        buffer.readByteArray()
                    }
                } catch (_: Exception) { null }
                if (continuation.isActive) continuation.resume(bytes)
            }
        })
    }

}
