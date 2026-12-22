package com.watermelon.data.di

import okhttp3.Interceptor
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.util.concurrent.atomic.AtomicInteger

/**
 * Makes googlevideo.com requests look like the YouTube client that issued the URL;
 * otherwise YouTube answers HTTP 403. Mirrors NewPipe's YoutubeHttpDataSource:
 *  - web / visionOS URLs (what NewPipeExtractor returns): POST with body `x\0`, byte range
 *    passed as `&range=a-b` in the query instead of a Range header, plus an `&rn=` counter.
 *    Web URLs also need youtube.com Origin/Referer; visionOS URLs need the visionOS UA.
 *  - Android-client URLs (what the yt-dlp fallback returns): the YouTube Android app UA.
 */
class YouTubeStreamHeadersInterceptor : Interceptor {

    private val requestNumber = AtomicInteger(0)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        if (!url.host.endsWith("googlevideo.com") || !url.encodedPath.startsWith("/videoplayback")) {
            return chain.proceed(request)
        }
        val urlString = url.toString()
        val isWeb = runCatching { YoutubeParsingHelper.isWebStreamingUrl(urlString) }.getOrDefault(false)
        val isVisionOs = runCatching { YoutubeParsingHelper.isVisionOsStreamingUrl(urlString) }.getOrDefault(false)

        if (!isWeb && !isVisionOs) {
            if (url.queryParameter("c")?.startsWith("ANDROID") == true) {
                return chain.proceed(request.newBuilder().header("User-Agent", ANDROID_UA).build())
            }
            return chain.proceed(request)
        }

        // "bytes=START-" or "bytes=START-END" -> START, END?
        val range = request.header("Range")?.removePrefix("bytes=")?.split("-")
        val start = range?.getOrNull(0)?.toLongOrNull() ?: 0L
        // YouTube now answers 403 to an open-ended "range=0-"; close it at the file's last
        // byte, which the URL carries as clen.
        val end = range?.getOrNull(1)?.toLongOrNull()
            ?: url.queryParameter("clen")?.toLongOrNull()?.minus(1)?.takeIf { it >= start }

        val newUrl = url.newBuilder()
            .removeAllQueryParameters("range")
            .removeAllQueryParameters("rn")
            .addQueryParameter("rn", requestNumber.getAndIncrement().toString())
            // Always send a range, even "0-": a request without one is throttled by YouTube to
            // roughly playback speed (a 3.5 MB song took ~106 s instead of ~1 s), so on a phone
            // connection the buffer ran dry within seconds and the song stopped.
            .addQueryParameter("range", "$start-${end ?: ""}")
            .build()

        val builder = request.newBuilder()
            .url(newUrl)
            .removeHeader("Range")
            .post(POST_BODY.toRequestBody(null))
            .header("User-Agent", if (isVisionOs) YoutubeParsingHelper.getVisionOsUserAgent(null) else DESKTOP_UA)
        if (isWeb) {
            builder.header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/")
                .header("Sec-Fetch-Dest", "empty")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Site", "cross-site")
        }

        val response = chain.proceed(builder.build())
        // With the range in the query YouTube replies 200 with just that slice. ExoPlayer
        // treats a 200 for a non-zero start as the whole file and would skip START bytes,
        // so report it as the 206 partial response it really is.
        if (response.code == 200 && start > 0) {
            val length = response.body?.contentLength() ?: -1L
            val contentRange = if (length > 0) "bytes $start-${start + length - 1}/*" else "bytes $start-/*"
            return response.newBuilder().code(206).header("Content-Range", contentRange).build()
        }
        return response
    }

    private companion object {
        val POST_BODY = byteArrayOf(0x78, 0)
        const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
        const val ANDROID_UA = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip"
    }
}
