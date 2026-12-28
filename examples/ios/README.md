# ImageKit Video Analytics — iOS demo

A SwiftUI app (iOS 15+) that plays videos with `AVPlayer` and tracks them with `ImageKitVideoAnalytics`. It
depends on the SDK through a local package reference to the repository root, so it always builds against
your working copy.

## What it does

- **Sources:** ImageKit HLS, ImageKit MP4, a broken URL (404, for the error path) and a custom URL field.
- **Integration:** `AVPlayerViewController` (`monitor(playerViewController:)`) or a custom view backed by
  `AVPlayerLayer` (`monitor(playerLayer:)`), with its own play/pause, ±10 s and Picture in Picture buttons.
- **Settings:** ImageKit id (set yours; the placeholder is `your_imagekit_id`), ingest environment
  (Production by default, or a custom URL), user id, custom dimensions `cd_1`–`cd_10`, debug logging. Changes apply to the next video
  opened. A custom dimension is kept only if its slot is registered in the dashboard.
- **Event log:** under the player and on its own screen. It shows the SDK's own log (every event and
  beacon when debug logging is on, warnings always), read back from the app's unified log. Tap an event to
  see its fields.
- **Report error** in the player screen calls `Monitor.reportError`.
- Background audio (`UIBackgroundModes` `audio`, audio session `.playback`) and Picture in Picture are
  enabled, so backgrounding, PiP and lock-screen playback can be tried on a device.

## Where beacons go

| Environment | Endpoint |
| --- | --- |
| Production (default) | `https://edge.vexio.io/b` (the SDK's default) |
| Custom | the URL you enter, e.g. a local ingest server at `http://127.0.0.1:8787/b` |

Custom sets `Config.ingestUrl`, an `@_spi(Internal)` property: apps that import the SDK normally
don't see it and always send to production. The endpoint in use is shown under the player.

The same events can be followed outside the app with
`log stream --predicate 'subsystem == "io.imagekit.video-analytics"'` (simulator: prefix with
`xcrun simctl spawn booted`), or in Console.app for a device.

## Requirements

Xcode 16 or later (the package uses Swift tools 6.0), and an iPhone on iOS 15 or later to run on a device.

## Run in the simulator

Open `VideoAnalyticsDemo.xcodeproj` in Xcode, pick an iPhone simulator and press Run (⌘R).

From the command line:

```sh
cd examples/ios
xcodebuild -project VideoAnalyticsDemo.xcodeproj -scheme VideoAnalyticsDemo \
  -destination 'platform=iOS Simulator,name=iPhone 17' -derivedDataPath build \
  CODE_SIGNING_ALLOWED=NO build
xcrun simctl boot 'iPhone 17'; open -a Simulator
xcrun simctl install booted build/Build/Products/Debug-iphonesimulator/VideoAnalyticsDemo.app
xcrun simctl launch booted io.imagekit.VideoAnalyticsDemo
```

Launch arguments override settings for one run, which helps scripted checks:
`-autoplay hls|mp4|broken` opens that source, `-integration playerLayer` picks the layer mode, and
`-ingestEnvironment custom -customIngestUrl http://127.0.0.1:8787/b` sends to a local endpoint.
`-autoplay` also takes an http(s) URL. `-autoWait NO` turns off `automaticallyWaitsToMinimizeStalling` (as
apps caching through `AVAssetResourceLoader` do) and resumes playback after a stall, as such apps must.
`-pauseAt 5` pauses once at 5 s and resumes 3 s later.

## Run on your iPhone with a free Apple ID

1. Xcode → Settings → Accounts → **+** → Apple ID, and sign in.
2. Select the **VideoAnalyticsDemo** target → Signing & Capabilities: keep **Automatically manage signing**,
   choose your **Personal Team**, and change the bundle identifier to something unique to you
   (e.g. `com.yourname.VideoAnalyticsDemo`). The default lives in `Signing.xcconfig`; you can change it there
   instead.
3. Connect the iPhone with a cable, unlock it and tap **Trust This Computer**.
4. On the iPhone, turn on Settings → Privacy & Security → **Developer Mode** and restart when asked
   (the option appears after the phone has been connected to Xcode once).
5. In Xcode pick the iPhone as the run destination and press Run.
6. The first launch is blocked until you trust your developer certificate: Settings → General →
   VPN & Device Management → your Apple ID → **Trust**. Then run again.

With a free account the app stops launching after 7 days; run it from Xcode again to renew. A free account
can have at most 3 of its apps installed on a device at a time.
