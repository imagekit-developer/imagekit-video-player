import Foundation

struct VideoSource: Identifiable, Hashable {
    var key = "custom"
    let title: String
    let subtitle: String
    let url: URL

    var id: URL { url }

    static let presets: [VideoSource] = [
        VideoSource(
            key: "hls",
            title: "ImageKit HLS",
            subtitle: "Adaptive, 360p–1080p",
            url: URL(string: "https://ik.imagekit.io/ikmedia/sample-video.mp4/ik-master.m3u8?tr=sr-360_480_720_1080")!
        ),
        VideoSource(
            key: "mp4",
            title: "ImageKit MP4",
            subtitle: "Progressive download",
            url: URL(string: "https://ik.imagekit.io/ikmedia/Internal%20Videos/VideoPlayerAnalytics/SampleDemonstration.mp4")!
        ),
        VideoSource(
            key: "broken",
            title: "Broken URL",
            subtitle: "404, exercises the error path",
            url: URL(string: "https://ik.imagekit.io/ikmedia/does-not-exist-video-analytics-demo.mp4")!
        ),
    ]

    /// `-autoplay hls|mp4|broken|<http(s) URL>` at launch opens that source, for scripted runs.
    static var autoplay: VideoSource? {
        guard let key = UserDefaults.standard.string(forKey: "autoplay") else { return nil }
        return presets.first { $0.key == key } ?? custom(key)
    }

    static func custom(_ text: String) -> VideoSource? {
        guard let url = URL(string: text.trimmingCharacters(in: .whitespaces)),
              url.scheme == "http" || url.scheme == "https",
              url.host != nil else { return nil }
        return VideoSource(title: "Custom URL", subtitle: url.absoluteString, url: url)
    }
}
