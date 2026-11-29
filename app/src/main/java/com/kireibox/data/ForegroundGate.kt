package com.kireibox.data

/**
 * Holds one value until the screen is in the foreground, then hands it over exactly once.
 *
 * OAuth uses this for returning an activity result and for retrying a connection if Android
 * restricts networking while the browser covers the app.
 */
internal class ForegroundGate<T : Any> {
    private var pending: T? = null
    private var foreground = false

    @Synchronized
    fun isForeground(): Boolean = foreground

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
