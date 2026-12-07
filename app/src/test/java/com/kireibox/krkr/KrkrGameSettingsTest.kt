package com.kireibox.krkr

import com.kireibox.data.KrkrGameSettings
import org.junit.Assert.assertFalse
import org.junit.Test

class KrkrGameSettingsTest {
    @Test
    fun startupDialogIsNotSkippedUnlessChosen() {
        assertFalse(KrkrGameSettings().skipStartupDialog)
    }
}
