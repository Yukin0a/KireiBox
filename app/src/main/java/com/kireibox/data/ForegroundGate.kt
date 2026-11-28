package com.kireibox.data

/**
 * Holds one value until the screen is in the foreground, then hands it over exactly once.
 *
 * The OAuth code exchange needs the network, and Android blocks the network of a backgrounded app (the
 * DNS lookup fails at once, `blocked=APP_BACKGROUND`). While the browser tab covers the login screen the
 * app *is* backgrounded, so a code that arrives then must wait until the tab hands back.
 */
internal class ForegroundGate<T : Any> {
    private var pending: T? = null
    private var foreground = false

    /** Offers [value]; returns it right away when in the foreground, otherwise keeps it for [setForeground]. */
    @Synchronized
    fun offer(value: T): T? {
        pending = value
        return release()
    }

    /** Records the foreground state; returns the waiting value when this brought the screen to the front. */
    @Synchronized
    fun setForeground(value: Boolean): T? {
        foreground = value
        return release()
    }

    private fun release(): T? {
        val value = pending
        if (!foreground || value == null) return null
        pending = null
        return value
    }
}
