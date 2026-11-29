package com.kireibox.auth

import com.kireibox.data.ForegroundGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundGateTest {
    @Test fun holdsTheCodeWhileTheBrowserCoversTheScreen() {
        val gate = ForegroundGate<String>()
        assertNull(gate.offer("code"))
        assertNull(gate.setForeground(false))
        assertEquals("code", gate.setForeground(true))
    }

    @Test fun releasesAtOnceWhenAlreadyInTheForeground() {
        val gate = ForegroundGate<String>()
        gate.setForeground(true)
        assertEquals("code", gate.offer("code"))
    }

    @Test fun handsTheValueOverOnlyOnce() {
        val gate = ForegroundGate<String>()
        gate.offer("code")
        assertEquals("code", gate.setForeground(true))
        assertNull(gate.setForeground(false))
        assertNull(gate.setForeground(true))
    }

    @Test fun aRetryIsHeldUntilTheNextForeground() {
        val gate = ForegroundGate<String>()
        assertFalse(gate.isForeground())
        gate.setForeground(true)
        assertTrue(gate.isForeground())
        assertEquals("code", gate.offer("code"))
        gate.setForeground(false)
        assertFalse(gate.isForeground())
        assertNull(gate.offer("code"))
        assertEquals("code", gate.setForeground(true))
    }
}
