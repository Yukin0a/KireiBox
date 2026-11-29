package com.kireibox.auth

import com.kireibox.data.LoopbackCallback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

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

    @Test fun aValidCallbackSendsTheBrowserBackIntoTheAppWithOnlyTheCodeAndState() {
        val callback = "$redirect?state=expected&code=a%2Bb%3D&iss=https%3A%2F%2Fevil.example&extra=1"
        val link = LoopbackCallback.returnLink(callback, "kireibox")
        assertEquals("kireibox://oauth/nextmoe?code=a%2Bb%3D&state=expected", link)
        assertEquals(
            "kireibox://oauth/nextmoe?state=expected&error=access_denied".split('?')[0],
            LoopbackCallback.returnLink("$redirect?state=expected&error=access_denied", "kireibox")!!.split('?')[0],
        )
        assertNull("nothing to hand on", LoopbackCallback.returnLink("$redirect?iss=x", "kireibox"))
        assertNull(LoopbackCallback.returnLink("not a uri", "kireibox"))
    }

    @Test fun theReplyProvidesAnAppLinkForAValidCallbackAndA400ForAnythingElse() {
        val link = "com.kireibox.app.debug://oauth/nextmoe?code=c&state=s"
        val ok = LoopbackCallback.reply(link).decodeToString()
        assertEquals("HTTP/1.1 200 OK", ok.lineSequence().first())
        assertTrue(ok.contains("""href="${link.replace("&", "&amp;")}">返回 KireiBox</a>"""))
        assertTrue(ok.contains("Referrer-Policy: no-referrer"))
        assertTrue(ok.contains("Connection: close"))
        val head = ok.substringBefore("\r\n\r\n")
        val body = ok.substringAfter("\r\n\r\n")
        assertEquals("Content-Length matches the body", body.toByteArray().size, Regex("Content-Length: (\\d+)").find(head)!!.groupValues[1].toInt())
        val bad = LoopbackCallback.reply(null).decodeToString()
        assertEquals("HTTP/1.1 400 Bad Request", bad.lineSequence().first())
        assertFalse(bad.contains("Location:"))
    }
}
