package com.kireibox.ui

import com.kireibox.ui.library.WinlatorGuideSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WinlatorGuideStepsTest {
    private val images = WinlatorGuideSteps.flatMap { it.images }

    @Test
    fun everyStepIsIllustrated() {
        assertEquals(4, WinlatorGuideSteps.size)
        WinlatorGuideSteps.forEach { step ->
            assertTrue(step.text, step.text.isNotBlank())
            assertTrue("no screenshot under 「${step.text}」", step.images.isNotEmpty())
        }
    }

    @Test
    fun everyScreenshotIsDescribedAndCaptioned() {
        images.forEach {
            assertTrue("screen readers need a description", it.description.isNotBlank())
            assertTrue("the visible caption says what to do", it.caption.isNotBlank())
        }
    }

    @Test
    fun noScreenshotIsUsedTwice() {
        assertEquals(images.size, images.map { it.resource }.toSet().size)
    }

    @Test
    fun theContainerStepWalksThroughTheWholeForm() {
        val containerStep = WinlatorGuideSteps[2]
        assertEquals(4, containerStep.images.size)
    }
}
