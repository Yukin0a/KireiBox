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

    private const val RETURN_TARGET = "oauth/nextmoe"

    /** The app keeps the authorization code in the listener. The link only brings it to the foreground. */
    fun returnLink(packageName: String): String = "$packageName://$RETURN_TARGET"

    fun returnPageUrl(redirect: String, state: String): URI =
        URI(redirect).resolve("/return?state=${URLEncoder.encode(state, "UTF-8")}")

    fun isReturnPageRequest(line: String, page: URI): Boolean =
        line == "GET ${page.rawPath}?${page.rawQuery} HTTP/1.1" ||
            line == "GET ${page.rawPath}?${page.rawQuery} HTTP/1.0"

    /**
     * Chrome can close its tab from the provider's redirect chain, even when Android restricts
     * the app's own background launch. If Chrome declines the launch, it opens our return page.
     */
    fun redirectReply(packageName: String, returnPage: URI): ByteArray {
        val fallback = URLEncoder.encode(returnPage.toString(), "UTF-8")
        val location = "intent://$RETURN_TARGET#Intent;scheme=$packageName;package=$packageName;S.browser_fallback_url=$fallback;end"
        return (
            "HTTP/1.1 302 Found\r\nLocation: $location\r\n" +
                "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        ).toByteArray(Charsets.UTF_8)
    }

    /**
     * Keeps a return link visible when Android blocks the app from coming to the front on its own.
     * A user tap gives the browser permission to launch the app.
     */
    fun reply(returnLink: String?): ByteArray {
        val body = if (returnLink != null) {
            val href = returnLink.replace("&", "&amp;")
            """
            <!doctype html><html lang="zh-CN">
            <meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>返回 KireiBox</title>
            <style>
            :root{color-scheme:light dark}
            body{font:1rem system-ui,sans-serif;max-width:28rem;margin:12vh auto;padding:1.5rem}
            a{display:inline-block;padding:.75rem 1rem;border:1px solid;border-radius:.6rem}
            </style>
            <h1>已收到 NextMoe 授权结果</h1>
            <p>如果页面没有自动返回，请点下面的按钮继续。</p>
            <p><a href="$href">返回 KireiBox</a></p>
            <p>如果按钮无法打开应用，请关闭此浏览器页并回到 KireiBox。</p>
            </html>
            """.trimIndent()
        } else {
            "无效的授权回调。"
        }.toByteArray(Charsets.UTF_8)
        val head =
            buildString {
                append(if (returnLink != null) "HTTP/1.1 200 OK\r\n" else "HTTP/1.1 400 Bad Request\r\n")
                append(if (returnLink != null) "Content-Type: text/html; charset=utf-8\r\n" else "Content-Type: text/plain; charset=utf-8\r\n")
                append("Cache-Control: no-store\r\n")
                append("Referrer-Policy: no-referrer\r\n")
                append("Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'\r\n")
                append("Content-Length: ").append(body.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
        return head.toByteArray(Charsets.UTF_8) + body
    }
}
