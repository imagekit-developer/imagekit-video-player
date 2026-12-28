package io.imagekit.videoanalytics.exoplayer2

import android.content.Context
import android.view.View
import com.google.android.exoplayer2.ExoPlayer
import io.imagekit.videoanalytics.AnalyticsConfig
import io.imagekit.videoanalytics.AnalyticsHandle
import io.imagekit.videoanalytics.internal.PlayerMonitors

/**
 * ImageKit video analytics for ExoPlayer 2.17–2.19.
 *
 * ```kotlin
 * ImageKitVideoAnalytics.monitor(context, exoPlayer, AnalyticsConfig("your_imagekit_id"), playerView)
 * ```
 */
object ImageKitVideoAnalytics {
    /**
     * Tracks `player` until it is released or the returned handle is disposed. Call on the player's
     * application thread. A second call for the same player replaces the first.
     *
     * @param playerView the view showing the player, for its size; optional, needed only on ExoPlayer 2.17
     *   when no surface is attached yet.
     */
    @JvmStatic
    @JvmOverloads
    fun monitor(context: Context, player: ExoPlayer, config: AnalyticsConfig, playerView: View? = null): AnalyticsHandle =
        PlayerMonitors.monitor(context, player, ExoPlayer2Bridge(player), config, playerView)
}
