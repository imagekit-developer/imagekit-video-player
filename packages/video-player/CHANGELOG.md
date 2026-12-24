# Changelog

## [1.0.0-beta.10]

- A play pressed while the source is still being prepared now plays that video once it is ready
- Fixed the playlist's `playOnSelect` option being ignored
- Added `setCustomDimensions()` / `getCustomDimensions()` to change analytics custom dimensions at runtime
- Analytics accuracy fixes: startup time, source URL, player size and replays are now reported correctly

## [1.0.0-beta.9]

- AI chapters and subtitles follow only the base video's trim (`so`, `eo`, `du`); trims inside a layer no longer leak into their URLs
- The default and frame posters of a trimmed video are taken from the trimmed video instead of the original

## [1.0.0-beta.8]

- Subtitles and chapters that are still being generated are now handled: the player no longer fails on a 202 response and logs that they are not ready yet
- Source files that are still processing are waited for, including when ImageKit redirects to the original in the meantime
- Added `@imagekit/video-player/utils` with the helpers that build the source, poster, subtitle and chapters URLs the player loads
- Skin colours are driven by the `--color-base`, `--color-text` and `--color-accent` tokens; unset tokens keep the existing look
- Tooltips and menu content inherit the player's font family
- Fixed the ±10s skip icons sitting above and left of the other control-bar icons

## [1.0.0-beta.7]

- Analytics: when the page is driven by automation (`navigator.webdriver` is `true`, e.g. Playwright, Puppeteer, Selenium), the analytics context includes `webdriver: true` so automated views can be flagged as bots
- ImageKit HLS/DASH streams (`ik-master.m3u8` / `ik-master.mpd`) on a browser with no H.264 decoder now fail with "This browser cannot decode H.264 video, which this adaptive (HLS/DASH) stream requires." instead of the generic "No compatible source was found for this media." The error code (4) is unchanged

## [1.0.0-beta.6]

- Fixed the quality menu showing two checkmarks after a rendition change: the selection now follows the user's choice (manual rendition or Auto) instead of the rendition currently playing
- Fixed the quality menu keeping the previous source's renditions (and logging an error on click) after switching from an HLS/DASH source to a progressive one
- Fixed manual rendition changes waiting for an already-downloaded segment to finish before switching to the new rendition
- Fixed caption settings selects being unreadable under host CSS resets
- Native Video.js `html5` options passed via `videoJsOptions` are now respected (`nativeTextTracks` is still forced to `false`)
- Accessibility (WCAG 2.1 AA): shoppable, recommendations, playlist, "Up next", context menu, floating player and logo now work with the keyboard and screen readers, with one visible focus ring and AA contrast in both skins
- Auto-advance now shows a cancellable "Up next in N" countdown. Recommendations and the shoppable post-play screen appear only if the viewer cancels it (previously they showed briefly before the next video)
- Light skin (`video-js-skin-light`) now covers the control bar, menus and big play button
- The focus ring follows `--color-accent`; new CSS tokens `--color-focus-ring` and `--color-focus-edge`
- Added `logo.logoAltText`, `kind: 'descriptions'` text tracks, and `upnextstart` / `upnextend` / `upnextcancel` events
- Keyboard shortcuts no longer catch Ctrl / Cmd / Alt combinations or keys pressed on the player's own controls
- Fixed stale recommendations showing over the next video, and an extra skip when choosing a playlist item during auto-advance
- Audio description: text descriptions only for now; described audio tracks are not supported yet

## [1.0.0-beta.5]

- Added playback analytics (QoE) tracking: enable via `analytics.enabled`

## [1.0.0-beta.4]

- Added support for Astro, by exporting component from `@imagekit/video-player/astro`

## [1.0.0-beta.3]

- Changed licensce to Apache-2.0

## [1.0.0-beta.2]

- Fix poster source URL handling

## [1.0.0-beta.1]

- Video player with adaptive streaming (HLS/DASH)
- Playlist support with chapters, subtitles, and shoppable features
- Chapter markers with translation support
- Subtitle highlight color customization
- Shoppable panel overlay
- Browser/IIFE, ESM, and CJS bundle support
