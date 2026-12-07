package com.kireibox

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kireibox.data.EngineType
import com.kireibox.data.Game
import com.kireibox.data.GameRepository
import com.kireibox.data.PlaySessionRepository
import com.kireibox.launch.LauncherGameLaunchBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Alpha20LaunchPersistenceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun settlementSurvivesCallerCancellationAndDoesNotDoubleCount() =
        runBlocking {
            val games = GameRepository(context)
            val sessions = PlaySessionRepository(context)
            val game = Game(title = "Alpha20 cancellation", rootUri = "test://alpha20-${System.nanoTime()}")
            games.insert(game)
            try {
                val session = sessions.startPlaySession(game.id, System.currentTimeMillis() - 10_000L, "external.test")
                assertTrue(sessions.markPlaySessionLaunched(session, System.currentTimeMillis() - 10_000L))
                val parent = Job()
                var deliveredToCancelledCaller = false
                val job =
                    CoroutineScope(parent + Dispatchers.Main).launch(start = CoroutineStart.UNDISPATCHED) {
                        LauncherGameLaunchBridge.finishExternalSession(context, session, 5_000L)
                        deliveredToCancelledCaller = true
                    }
                parent.cancel()
                job.join()
                assertTrue(job.isCancelled)
                assertFalse(deliveredToCancelledCaller)
                assertEquals(5_000L, games.findById(game.id)!!.totalPlayTime)
                LauncherGameLaunchBridge.finishExternalSession(context, session, 5_000L)
                assertEquals(5_000L, games.findById(game.id)!!.totalPlayTime)
                assertFalse(sessions.getOpenPlaySessions().any { it.sessionId == session })
            } finally {
                games.delete(game.id)
            }
        }

    @Test
    fun androidAppLaunchAndReturnSettleThroughTheDirectSessionStore() =
        runBlocking {
            val games = GameRepository(context)
            val game =
                Game(
                    title = "Alpha20 Android launch",
                    engine = EngineType.ANDROID_APP,
                    rootUri = "android-app://com.android.settings",
                    emulatorPackage = "com.android.settings",
                )
            games.insert(game)
            try {
                val result = LauncherGameLaunchBridge.launch(context, game)
                assertTrue(result.message, result.success)
                assertEquals(LauncherGameLaunchBridge.LaunchHandoff.EXTERNAL_APP, result.handoff)
                LauncherGameLaunchBridge.finishExternalSession(context, result.sessionId, 6_000L)
                assertEquals(6_000L, games.findById(game.id)!!.totalPlayTime)
                LauncherGameLaunchBridge.recoverPlaySessions(context)
                assertEquals(6_000L, games.findById(game.id)!!.totalPlayTime)
            } finally {
                games.delete(game.id)
            }
        }

    @Test
    fun invalidLaunchReturnsFailureWithoutOpeningASession() =
        runBlocking {
            val result = LauncherGameLaunchBridge.launch(context, Game(engine = EngineType.UNKNOWN))
            assertFalse(result.success)
            assertEquals(-1L, result.sessionId)
            assertEquals(LauncherGameLaunchBridge.LaunchHandoff.NONE, result.handoff)
        }
}
