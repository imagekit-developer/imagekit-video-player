# ImageKit Video Analytics — Android demo

A Compose app (Android 7.0+, API 24) that plays videos with ExoPlayer and tracks them with
`io.imagekit:video-analytics-exoplayer2`. Gradle substitutes that dependency with the `:exoplayer2` module of
`packages/video-analytics-android` (a composite build), so the app always builds against your working copy.

## What it does

- **Sources:** ImageKit HLS, ImageKit DASH, ImageKit MP4, a broken URL (404, for the error path) and a custom
  URL field.
- **Integration:** `StyledPlayerView` passed to `monitor()`, or a bare `TextureView` / `SurfaceView` (no view
  passed; the size comes from the surface) with its own play/pause and ±10 s buttons.
- **Settings:** ImageKit id (default `nnstage`), ingest environment (Stage by default, Production, or a custom
  URL), user id, custom dimensions `cd_1`–`cd_10`, debug logging. Changes apply to the next video opened. A
  custom dimension is kept only if its slot is registered in the dashboard.
- **Event log:** under the player and on its own screen. It shows the SDK's own log (every event and beacon
  when debug logging is on, warnings always), taken from the SDK through an internal log listener. Tap an
  event to see its fields.
- **Report error** in the player screen calls `AnalyticsHandle.reportError`.
- Audio focus and "becoming noisy" are handled by ExoPlayer, so a call, another app's audio or unplugged
  headphones pause playback.
- Rotation keeps the activity (`configChanges`), so the view survives. Home sends a `visibility_hidden`
  beacon and playback continues in the background.

## Where beacons go

| Environment | Endpoint |
| --- | --- |
| Stage (default) | `https://stage-ikedge.imagekit.io/b` |
| Production | `https://edge.vexio.io/b` (the SDK's default) |
| Custom | the URL you enter, e.g. a local ingest server at `http://10.0.2.2:8787/b` (the host from the emulator) |

Stage and Custom set `AnalyticsConfig.ingestUrl`, which needs `@OptIn(InternalImageKitApi::class)`: apps
normally don't touch it and always send to production. The endpoint in use is shown under the player.
Cleartext HTTP is allowed so a local ingest server works.

The same events can be followed outside the app with `adb logcat -s IKAnalytics`. Some phones (e.g. Oppo,
Realme, OnePlus, Huawei) drop info-level lines from Logcat unless logging is turned on in their developer
settings; the in-app log does not depend on it.

## Requirements

JDK 17+ and the Android SDK with platform `android-37.0` (Android Studio installs both). Put the SDK path in
`local.properties` (`sdk.dir=...`) or `ANDROID_HOME`.

## Run on an emulator or device

Open `examples/android` in Android Studio and press Run.

From the command line:

```sh
cd examples/android
./gradlew :app:installDebug
adb shell am start -n io.imagekit.videoanalyticsdemo/.MainActivity
```

Launch extras override settings for one run, which helps scripted checks: `--es autoplay hls|dash|mp4|broken`
opens that source, `--es integration playerView|textureView|surfaceView` picks the view, and
`--es ingestEnvironment custom --es customIngestUrl http://10.0.2.2:8787/b` sends to a local endpoint.

To try another ExoPlayer version: `./gradlew :app:installDebug -PexoplayerVersion=2.19.1`.

On a phone, turn on Developer options → USB debugging, connect it and accept the prompt; `adb devices` should
list it.
