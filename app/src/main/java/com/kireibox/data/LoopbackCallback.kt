package com.kireibox.data

import java.io.InputStream
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** Only a bounded origin-form request for this session can complete native authorization. */
internal object LoopbackCallback {
    const val MAX_HEAD_BYTES = 8192

    /**
     * Reads the whole request head and returns its request line. The headers must be drained before the
     * reply: closing a socket with unread input resets it, and the browser then shows a connection error
     * instead of the page. Null when the head is oversized or no complete line arrived.
     */
    fun readRequestLine(input: InputStream): String? {
        var total = 0
        var first: String? = null
        var headEnded = false
        val line = StringBuilder()
        while (!headEnded) {
            val byte = input.read()
            if (byte < 0) break
            if (++total > MAX_HEAD_BYTES) return null
            if (byte == '\n'.code) {
                val text = line.toString().trimEnd('\r')
                when (first) {
                    null -> first = text
                    else -> headEnded = text.isEmpty()
                }
                line.setLength(0)
            } else {
                line.append(byte.toChar())
            }
        }
        return first
    }

    fun parse(
        line: String,
        redirect: String,
        expectedState: String?
    ): String? =
        runCatching {
            require(line.length < MAX_HEAD_BYTES && !expectedState.isNullOrBlank())
            val parts = line.trim().split(' ')
            require(parts.size == 3 && parts[0] == "GET" && parts[2] in setOf("HTTP/1.0", "HTTP/1.1"))
            require(parts[1].startsWith("/callback?") && !parts[1].contains('#'))
            val base = URI(redirect)
            val target = base.resolve(parts[1])
            require(target.host == "127.0.0.1" && target.port == base.port && target.path == "/callback")
            val fields =
                target.rawQuery.split('&').map {
                    val pair = it.split('=', limit = 2)
                    URLDecoder.decode(pair[0], "UTF-8") to URLDecoder.decode(pair.getOrElse(1) { "" }, "UTF-8")
                }
            require(fields.map { it.first }.distinct().size == fields.size)
            val query = fields.toMap()
            require(query["state"] == expectedState)
            require(!query["code"].isNullOrBlank() || !query["error"].isNullOrBlank())
            target.toString()
        }.getOrNull()

    /** The only parameters a callback hands on: the code and state to exchange, or the refusal. */
    private val forwarded = listOf("code", "state", "error", "error_description")

    /**
     * Where to send the browser once a valid [callback] was received: `scheme://oauth/nextmoe` carrying only
     * the code and state (or the refusal). The app registers the scheme for AppAuth already, so the system
     * browser hands straight back to KireiBox and closes its tab — no one has to leave the browser by hand.
     */
    fun returnLink(
        callback: String,
        scheme: String,
    ): String? =
        runCatching {
            val fields =
                URI(callback).rawQuery.split('&').associate {
                    val pair = it.split('=', limit = 2)
                    URLDecoder.decode(pair[0], "UTF-8") to URLDecoder.decode(pair.getOrElse(1) { "" }, "UTF-8")
                }
            val kept = forwarded.mapNotNull { key -> fields[key]?.let { "$key=${URLEncoder.encode(it, "UTF-8")}" } }
            require(kept.isNotEmpty())
            "$scheme://oauth/nextmoe?${kept.joinToString("&")}"
        }.getOrNull()

    /**
     * The reply to one loopback connection: a redirect into the app for a valid callback ([returnLink]), a 400
     * for anything else. A redirect, not a page that navigates by script: browsers only open another app from
     * a redirect that follows the user's own tap, and the tap on 授权 is exactly what led here.
     */
    fun reply(returnLink: String?): ByteArray {
        val ok = returnLink != null
        val body =
            (if (ok) "授权结果已收到，正在返回 KireiBox…\n如果没有自动返回，请点左上角 × 关闭此页，登录会自动完成。" else "无效的授权回调。").toByteArray(Charsets.UTF_8)
        val head =
            buildString {
                append(if (ok) "HTTP/1.1 302 Found\r\n" else "HTTP/1.1 400 Bad Request\r\n")
                if (returnLink != null) append("Location: ").append(returnLink).append("\r\n")
                append("Content-Type: text/plain; charset=utf-8\r\n")
                append("Cache-Control: no-store\r\n")
                append("Content-Length: ").append(body.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
        return head.toByteArray(Charsets.UTF_8) + body
    }
}
