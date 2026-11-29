package com.kireibox.auth

import com.kireibox.data.LoopbackCallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.URLDecoder

class LoopbackCallbackTest {
    private val redirect = "http://127.0.0.1:54321/callback"

    @Test fun acceptsOnlyMatchingSessionAndExactPath() {
        assertEquals("$redirect?state=expected&code=abc", LoopbackCallback.parse("GET /callback?state=expected&code=abc HTTP/1.1", redirect, "expected"))
        listOf(
            "GET /callback?state=wrong&code=abc HTTP/1.1",
            "GET /callback?state=expected&state=wrong&code=abc HTTP/1.1",
            "GET /favicon.ico HTTP/1.1",
            "POST /callback?state=expected&code=abc HTTP/1.1",
            "GET http://evil.example/callback?state=expected&code=abc HTTP/1.1",
            "GET /callback?state=expected&code=%XY HTTP/1.1",
            "GET /callback?state=expected HTTP/1.1",
        ).forEach { assertNull(it, LoopbackCallback.parse(it, redirect, "expected")) }
        assertNotNull(LoopbackCallback.parse("GET /callback?state=expected&error=access_denied HTTP/1.1", redirect, "expected"))
    }

    @Test fun readsTheRequestLineAndDrainsTheHead() {
        val input = ByteArrayInputStream("GET /callback?state=s&code=c HTTP/1.1\r\nHost: 127.0.0.1\r\nAccept: */*\r\n\r\nNEXT".toByteArray())
        assertEquals("GET /callback?state=s&code=c HTTP/1.1", LoopbackCallback.readRequestLine(input))
        // Everything up to the blank line was consumed, so closing the socket sends no reset.
        assertEquals("NEXT", input.readBytes().decodeToString())
    }

    @Test fun silentOrOversizedConnectionsYieldNoRequest() {
        // A browser preconnect that closes without writing anything.
        assertNull(LoopbackCallback.readRequestLine(ByteArrayInputStream(ByteArray(0))))
        // A line that never ends.
        assertNull(LoopbackCallback.readRequestLine(ByteArrayInputStream("GET /callback".toByteArray())))
        val huge = "GET /callback HTTP/1.1\r\nX: " + "a".repeat(LoopbackCallback.MAX_HEAD_BYTES) + "\r\n\r\n"
        assertNull(LoopbackCallback.readRequestLine(ByteArrayInputStream(huge.toByteArray())))
        // A head cut off after the request line still yields that line; parse() decides whether it is valid.
        assertEquals("GET / HTTP/1.1", LoopbackCallback.readRequestLine(ByteArrayInputStream("GET / HTTP/1.1\nHost: x\n".toByteArray())))
    }

    @Test fun theReplyProvidesAnAppLinkForAValidCallbackAndA400ForAnythingElse() {
        val link = LoopbackCallback.returnLink("com.kireibox.app.debug")
        assertEquals("com.kireibox.app.debug://oauth/nextmoe", link)
        val ok = LoopbackCallback.reply(link).decodeToString()
        assertEquals("HTTP/1.1 200 OK", ok.lineSequence().first())
        assertTrue(ok.contains("""href="$link">返回 KireiBox</a>"""))
        assertTrue(ok.contains("Referrer-Policy: no-referrer"))
        assertTrue(ok.contains("Connection: close"))
        val head = ok.substringBefore("\r\n\r\n")
        val body = ok.substringAfter("\r\n\r\n")
        assertEquals("Content-Length matches the body", body.toByteArray().size, Regex("Content-Length: (\\d+)").find(head)!!.groupValues[1].toInt())
        val bad = LoopbackCallback.reply(null).decodeToString()
        assertEquals("HTTP/1.1 400 Bad Request", bad.lineSequence().first())
        assertFalse(bad.contains("Location:"))
    }

    @Test fun chromeReturnsDirectlyToTheCorrectPackageWithAStateBoundFallback() {
        val app = "com.kireibox.app.debug"
        val page = LoopbackCallback.returnPageUrl(redirect, "s")
        val reply = LoopbackCallback.redirectReply(app, page).decodeToString()
        assertEquals("HTTP/1.1 302 Found", reply.lineSequence().first())
        val location = reply.lineSequence().first { it.startsWith("Location: ") }
        assertTrue(location.startsWith("Location: intent://oauth/nextmoe#Intent;scheme=$app;package=$app;"))
        val fallback = location.substringAfter("S.browser_fallback_url=").substringBefore(";end")
        assertEquals("http://127.0.0.1:54321/return?state=s", URLDecoder.decode(fallback, "UTF-8"))
        assertTrue(LoopbackCallback.isReturnPageRequest("GET /return?state=s HTTP/1.1", page))
        assertFalse(LoopbackCallback.isReturnPageRequest("GET /return?state=other HTTP/1.1", page))
        assertFalse(LoopbackCallback.isReturnPageRequest("POST /return?state=s HTTP/1.1", page))
        assertFalse(LoopbackCallback.isReturnPageRequest("GET /return HTTP/1.1", page))
    }
}
