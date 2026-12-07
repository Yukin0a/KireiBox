package com.kireibox.shortcut

import com.kireibox.launch.DesktopGameShortcutFactory
import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopGameShortcutFactoryTest {
    @Test fun shortcutIdIsStablePerDatabaseGame() {
        assertEquals("kireibox-game-42", DesktopGameShortcutFactory.shortcutId(42))
    }
}
