# ImageKit Video Analytics for Android

Playback analytics for ExoPlayer: views, startup time, rebuffering, errors, bitrate and renditions, reported to
your ImageKit dashboard. It sends the same data as the ImageKit web player and iOS SDK.

## Requirements

- ExoPlayer 2.17.0–2.19.1 (`com.google.android.exoplayer`). Media3 is not supported yet.
- Android 5.0+ (`minSdk` 21).
- Kotlin 1.9 or later, or Java 8 or later.
- The `INTERNET` permission in your app, which any app that streams video already has.

## Install

<!-- x-release-please-start-version -->
```kotlin
dependencies {
    implementation("io.imagekit:video-analytics-exoplayer2:1.0.0-beta.10")
}
```
<!-- x-release-please-end -->

The SDK uses the ExoPlayer version your app already has and adds no other dependency besides `kotlin-stdlib`.
It ships its own R8 / ProGuard rules, so minified apps need no extra configuration.

## Usage

Call `monitor()` once, after creating the player:

```kotlin
import io.imagekit.videoanalytics.AnalyticsConfig
import io.imagekit.videoanalytics.exoplayer2.ImageKitVideoAnalytics

val player = ExoPlayer.Builder(context).build()
playerView.player = player

ImageKitVideoAnalytics.monitor(context, player, AnalyticsConfig("your_imagekit_id"), playerView)

player.setMediaItem(MediaItem.fromUri("https://ik.imagekit.io/your_imagekit_id/video.mp4/ik-master.m3u8"))
player.prepare()
player.play()
```

- Call it on the player's application thread (the main thread unless you set another looper).
- Each media item is its own view, including items of a playlist.
- Tracking stops when you call `player.release()`, so there is nothing else to clean up. To stop earlier, call
  `dispose()` on the handle `monitor()` returns.
- `playerView` is optional. It gives the player size on ExoPlayer 2.17 before a surface is attached; on 2.18+
  the size comes from the player. Any view works: `StyledPlayerView`, `PlayerView`, Compose, or a bare
  `TextureView` / `SurfaceView`.
- Calling `monitor()` on a player that is already playing works: that view's startup time is not measured.

From Java:

```java
AnalyticsConfig config = new AnalyticsConfig.Builder("your_imagekit_id").userId("user-42").build();
ImageKitVideoAnalytics.monitor(context, player, config, playerView);
```

## Configuration

```kotlin
AnalyticsConfig(
    imagekitId = "your_imagekit_id",
    userId = "user-42",                           // your own viewer id, optional
    customDimensions = mapOf("cd_1" to "premium"), // slots registered in the dashboard
    mapError = { error -> null },                 // rewrite an error before it is sent, or null to keep it
    debug = false,                                // log every event and beacon to Logcat, tag IKAnalytics
)
```

Custom dimensions use keys `cd_1`, `cd_2`, …. Each slot must be registered in the ImageKit dashboard, and the
server drops values over 256 bytes.

## The handle

`monitor()` returns an `AnalyticsHandle`. The player keeps it alive, so you only need to store it to call it:

| Method | Use |
| --- | --- |
| `setCustomDimensions(map)` | Replace the custom dimensions, e.g. after the viewer signs in. Events already recorded keep the old values. |
| `getCustomDimensions()` | The custom dimensions in effect. |
| `reportError(ErrorInfo)` | Report an error that doesn't stop playback. Fatal player errors are reported automatically. |
| `setPlayerSize(widthDp, heightDp)` | Only for ExoPlayer 2.17 with no surface attached and no `playerView` passed. |
| `dispose()` | Stop tracking before `player.release()`, sending what is pending. |

## Errors

Fatal player errors are reported with `PlaybackException.getErrorCodeName()` as the code (for example
`ERROR_CODE_IO_BAD_HTTP_STATUS`), and the HTTP status, failing URL and playhead as context. Load errors that the
player retries are not reported.

## Development

Gradle root: this folder. Modules:

```text
core/         plain JVM: the analytics core, a line-by-line port of packages/video-analytics-core
common/       Android platform and all player-independent adapter logic, public types
exoplayer2/   ExoPlayer 2 binding (ExoPlayer is compileOnly, compiled against 2.17.0)
```

```sh
./gradlew test                                   # tests on ExoPlayer 2.17.0
./gradlew test -Pexoplayer2TestVersion=2.19.1    # tests on another ExoPlayer version
```

`:core` runs the golden fixtures shared with the web and iOS implementations
(`packages/video-analytics-core/test/fixtures`). A change to the analytics behaviour goes into all three in the
same PR.

Needs JDK 17+ and the Android SDK (`ANDROID_HOME` or `local.properties`). The demo app in
[`examples/android`](../../examples/android) builds against this folder, so you can try changes on a device.

## Releasing

1. Merge the open `android` release PR. release-please keeps it up to date with the next version and changelog.
2. That creates the `android-v<version>` release. The
   [Publish Android SDK](../../.github/workflows/publish-android.yml) workflow runs the tests and uploads
   `io.imagekit:video-analytics-core`, `-common` and `-exoplayer2` to Maven Central.
3. In the [Central Portal](https://central.sonatype.com/publishing/deployments), check the deployment and press
   Publish. It shows up on Maven Central within about 30 minutes.

`./gradlew publishToMavenLocal` builds the same artifacts into `~/.m2` without a signing key.
