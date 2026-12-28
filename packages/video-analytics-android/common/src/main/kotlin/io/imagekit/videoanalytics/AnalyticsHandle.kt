package io.imagekit.videoanalytics

/**
 * Controls one monitored player. The player keeps it alive until [dispose] or until the player is
 * released, so the app does not need to store it. Call it on the player's application thread.
 */
interface AnalyticsHandle {
    /** Replaces all custom dimensions; events already recorded keep the previous values. */
    fun setCustomDimensions(dimensions: Map<String, String>)

    fun getCustomDimensions(): Map<String, String>

    /** Reports an error without ending the view (a fatal player error ends it). Goes through [AnalyticsConfig.mapError]. */
    fun reportError(error: ErrorInfo)

    /**
     * The size the player is shown at, in dp. Only needed when it cannot be read from the player:
     * ExoPlayer 2.17 before a surface is attached, without a `playerView` passed to `monitor`.
     */
    fun setPlayerSize(widthDp: Float, heightDp: Float)

    /** Ends the view, ships what is pending and stops observing the player. */
    fun dispose()
}
