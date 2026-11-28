package com.kireibox.auth

import com.kireibox.data.ForegroundGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        gate.setForeground(true)
        assertEquals("code", gate.offer("code"))
        gate.setForeground(false)
        assertNull(gate.offer("code"))
        assertEquals("code", gate.setForeground(true))
    }
}
