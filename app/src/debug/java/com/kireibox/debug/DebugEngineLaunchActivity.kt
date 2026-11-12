package com.kireibox.debug

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Debug builds only: lets `adb shell am start` reach the engine activities, which are not
 * exported. `--es target <activity class>` plus the engine's own extras, e.g.
 * `am start -n com.kireibox.app.debug/com.kireibox.debug.DebugEngineLaunchActivity
 *  --es target com.yuri.onscripter.ONScripter --es path /sdcard/KTest/Yosuga`.
 */
class DebugEngineLaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = intent.getStringExtra("target")
        if (target != null) {
            val forward = Intent(intent).setClassName(this, target)
            forward.removeExtra("target")
            forward.flags = Intent.FLAG_ACTIVITY_NEW_TASK
            startActivity(forward)
        }
        finish()
    }
}
