package io.imagekit.videoanalyticsdemo

import android.net.Uri

private const val DEMO_VIDEO = "https://ik.imagekit.io/ikmedia/Internal%20Videos/VideoPlayerAnalytics/SampleDemonstration.mp4"

data class VideoSource(val key: String, val title: String, val subtitle: String, val url: String) {
    companion object {
        val presets = listOf(
            VideoSource(
                "hls",
                "ImageKit HLS",
                "Adaptive, 360p–1080p",
                "$DEMO_VIDEO/ik-master.m3u8?tr=sr-360_480_720_1080",
            ),
            VideoSource(
                "dash",
                "ImageKit DASH",
                "Adaptive, 360p–1080p",
                "$DEMO_VIDEO/ik-master.mpd?tr=sr-360_480_720_1080",
            ),
            VideoSource(
                "mp4",
                "ImageKit MP4",
                "Progressive download, 4K",
                DEMO_VIDEO,
            ),
            VideoSource(
                "broken",
                "Broken URL",
                "404, exercises the error path",
                "https://ik.imagekit.io/ikmedia/does-not-exist-video-analytics-demo.mp4",
            ),
        )

        fun custom(text: String): VideoSource? {
            val uri = Uri.parse(text.trim())
            if (uri.scheme != "http" && uri.scheme != "https" || uri.host.isNullOrEmpty()) return null
            return VideoSource("custom", "Custom URL", uri.toString(), uri.toString())
        }
    }
}
