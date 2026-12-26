package com.wtube.lite.nativeplayer

import java.net.HttpURLConnection
import java.net.URL
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/** NewPipeExtractor's HTTP client. It sends no cookies: the user's account is never involved. */
object ExtractorDownloader : Downloader() {
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    private const val TIMEOUT_MS = 10_000

    override fun execute(request: Request): Response {
        val connection = URL(request.url()).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.requestMethod = request.httpMethod()
        connection.setRequestProperty("User-Agent", USER_AGENT)
        request.headers().forEach { (name, values) ->
            connection.setRequestProperty(name, null)
            values.forEach { connection.addRequestProperty(name, it) }
        }
        try {
            request.dataToSend()?.let { data ->
                connection.doOutput = true
                connection.outputStream.use { it.write(data) }
            }
            val code = connection.responseCode
            if (code == 429) throw ReCaptchaException("YouTube pide un captcha", request.url())
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            return Response(
                code,
                connection.responseMessage,
                connection.headerFields,
                body,
                connection.url.toString()
            )
        } finally {
            connection.disconnect()
        }
    }
}
