package com.kireibox.ui

import org.junit.Assert.assertTrue
import org.junit.Test

class MainNavigationCrossfadeTest {
    private fun source(): String {
        return UiSourceFiles.all()
    }

    @Test
    fun `outer page crossfade is instant when reduced motion is enabled`() {
        val src = source()
        val marker = src.indexOf("mainNavigation")
        assertTrue("mainNavigation Crossfade missing", marker >= 0)
        val start = src.lastIndexOf("targetState = state.tab", marker)
        assertTrue("tab transition missing", start >= 0)
        val block = src.substring(start, marker)
        assertTrue(
            "reduced motion must switch tabs instantly, got: $block",
            block.contains("if (reducedMotion) {") && block.contains("fadeIn(tween(0)) togetherWith fadeOut(tween(0))"),
        )
    }
}
