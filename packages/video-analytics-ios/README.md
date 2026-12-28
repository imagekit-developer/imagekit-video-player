# ImageKit Video Analytics for iOS

Playback analytics for `AVPlayer`: views, startup time, rebuffering, errors, bitrate and renditions, reported to
your ImageKit dashboard. It sends the same data as the ImageKit web player and Android SDK.

> Not released yet. The first release will be tagged `1.0.0-beta.10`; until then, depend on a branch or commit of this
> repository.

## Requirements

- iOS 15 or later.
- Xcode 16 or later (Swift tools 6.0).
- Swift Package Manager. CocoaPods is not supported.

## Install

<!-- x-release-please-start-version -->

In Xcode: **File → Add Package Dependencies…**, enter
`https://github.com/imagekit-developer/imagekit-video-player`, choose **Up to Next Major Version** from `1.0.0-beta.10`,
and add the **ImageKitVideoAnalytics** library to your app target.

Or in `Package.swift`:

```swift
dependencies: [
    .package(url: "https://github.com/imagekit-developer/imagekit-video-player", from: "1.0.0-beta.10"),
],
targets: [
    .target(name: "YourApp", dependencies: [
        .product(name: "ImageKitVideoAnalytics", package: "imagekit-video-player"),
    ]),
]
```

<!-- x-release-please-end -->

The SDK has no dependencies besides Apple's frameworks.

## Usage

Call `monitor` once, on the main actor, with whatever shows the player:

```swift
import AVKit
import ImageKitVideoAnalytics

let player = AVPlayer(url: URL(string: "https://ik.imagekit.io/your_imagekit_id/video.mp4/ik-master.m3u8")!)
let controller = AVPlayerViewController()
controller.player = player

ImageKitVideoAnalytics.monitor(playerViewController: controller, imagekitId: "your_imagekit_id")
player.play()
```

| How the video is shown | Call |
| --- | --- |
| `AVPlayerViewController` | `monitor(playerViewController:imagekitId:config:)` |
| Your own view backed by `AVPlayerLayer` | `monitor(playerLayer:imagekitId:config:)` |
| Anything else | `monitor(player:playerSize:imagekitId:config:)`, then `setPlayerSize(_:)` when the size changes |

- The player size and the up/downscale of the video are read from the controller or layer you pass.
- Each item is its own view: `replaceCurrentItem(with:)` and an `AVQueuePlayer` moving to its next item start a
  new one. Looping the same item (e.g. `AVPlayerLooper`) stays one view.
- Tracking ends when the `AVPlayer` is deallocated, so there is nothing to clean up. To stop earlier, call
  `dispose()` on the returned monitor. A second `monitor` call for the same player replaces the first.
- Calling `monitor` on a player whose video has already played works: that view's startup time is not measured.

## Configuration

```swift
let config = ImageKitVideoAnalytics.Config(
    userId: "user-42",                        // your own viewer id, optional
    customDimensions: ["cd_1": "premium"],    // slots registered in the dashboard
    mapError: { error in nil },               // rewrite an error before it is sent, or nil to keep it
    debug: false                              // log every event and beacon
)
ImageKitVideoAnalytics.monitor(playerViewController: controller, imagekitId: "your_imagekit_id", config: config)
```

Custom dimensions use keys `cd_1`, `cd_2`, …. Each slot must be registered in the ImageKit dashboard, and the
server drops values over 256 bytes.

With `debug` on, events and beacons go to the unified log under subsystem `io.imagekit.video-analytics`. Follow
them in Console.app, or from the simulator with
`xcrun simctl spawn booted log stream --predicate 'subsystem == "io.imagekit.video-analytics"'`.

## The monitor

`monitor` returns an `ImageKitVideoAnalytics.Monitor`. The player keeps it alive, so you only need to store it
to call it:

| Method | Use |
| --- | --- |
| `setCustomDimensions(_:)` | Replace the custom dimensions, e.g. after the viewer signs in. Events already recorded keep the old values. |
| `getCustomDimensions()` | The custom dimensions in effect. |
| `reportError(_:)` | Report an error that doesn't stop playback. Fatal player errors are reported automatically. |
| `setPlayerSize(_:)` | The size the player is shown at, in points, for a monitor created with `playerSize`. |
| `dispose()` | Stop tracking before the player goes away, sending what is pending. |

## Errors

Fatal player errors are reported with `domain:code` as the code (for example `NSURLErrorDomain:-1100`), and the
HTTP status, failing URL and playhead as context.

## Privacy

The SDK includes a privacy manifest. It declares performance data and product interaction, collected for
analytics, not linked to the user's identity and not used for tracking. If you pass a `userId` that identifies a
person, account for that in your app's privacy details.

## Development

The package is defined by `Package.swift` at the repository root; the sources are here:

```text
Sources/ImageKitVideoAnalyticsCore/   the analytics core, a line-by-line port of packages/video-analytics-core
Sources/ImageKitVideoAnalytics/       the AVPlayer adapter, iOS platform, transport and public API
```

```sh
swift test   # from the repository root: core golden fixtures and adapter unit tests, on macOS
xcodebuild test -scheme ImageKitVideoAnalytics \
  -destination 'platform=iOS Simulator,name=iPhone 17' CODE_SIGNING_ALLOWED=NO   # adds the AVPlayer tests
```

The core runs the golden fixtures shared with the web and Android implementations
(`packages/video-analytics-core/test/fixtures`). A change to the analytics behaviour goes into all three in the
same PR.

The demo app in [`examples/ios`](../../examples/ios) builds against this working copy, so you can try changes in
the simulator or on a phone.
