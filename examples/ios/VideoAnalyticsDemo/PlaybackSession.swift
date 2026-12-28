import AVFoundation
import AVKit
import Combine
import ImageKitVideoAnalytics

/// One player and its analytics monitor, for one visit to the player screen.
@MainActor
final class PlaybackSession: ObservableObject {
    let player: AVPlayer
    let settings = DemoSettings.current()
    private(set) var monitor: ImageKitVideoAnalytics.Monitor?
    private(set) var pictureInPicture: AVPictureInPictureController?

    private var wantsToPlay = true
    private var resumeTimer: Timer?
    private var pauseObserver: Any?

    /// `-autoWait NO` turns off `automaticallyWaitsToMinimizeStalling`, as apps caching through
    /// `AVAssetResourceLoader` do. Playback then stops on a dry buffer, and like such apps the demo calls
    /// `play()` again once the item is likely to keep up. Pauses from `AVPlayerViewController`'s own
    /// controls are not seen, so this mode suits scripted runs with the play/pause button of the layer mode.
    init(url: URL) {
        player = AVPlayer(url: url)
        let defaults = UserDefaults.standard
        guard defaults.object(forKey: "autoWait") != nil, !defaults.bool(forKey: "autoWait") else { return }
        player.automaticallyWaitsToMinimizeStalling = false
        resumeTimer = Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.resumeIfReady() }
        }
    }

    private func resumeIfReady() {
        guard wantsToPlay, player.rate == 0, let item = player.currentItem, item.isPlaybackLikelyToKeepUp,
              item.currentTime() < item.duration
        else { return }
        player.play()
    }

    func attach(playerViewController: AVPlayerViewController) {
        guard monitor == nil else { return }
        monitor = ImageKitVideoAnalytics.monitor(
            playerViewController: playerViewController,
            imagekitId: settings.imagekitId,
            config: settings.config
        )
        player.play()
        schedulePauseForScriptedRun()
    }

    /// `-pauseAt <seconds>` pauses once at that playhead and resumes 3 s later, for scripted runs.
    private func schedulePauseForScriptedRun() {
        let pauseAt = UserDefaults.standard.double(forKey: "pauseAt")
        guard pauseAt > 0 else { return }
        let time = NSValue(time: CMTime(seconds: pauseAt, preferredTimescale: 600))
        pauseObserver = player.addBoundaryTimeObserver(forTimes: [time], queue: .main) { [weak self] in
            MainActor.assumeIsolated {
                guard let self, let observer = self.pauseObserver else { return }
                self.player.removeTimeObserver(observer)
                self.pauseObserver = nil
                self.togglePlayPause()
                DispatchQueue.main.asyncAfter(deadline: .now() + 3) { self.togglePlayPause() }
            }
        }
    }

    func attach(playerLayer: AVPlayerLayer) {
        guard monitor == nil else { return }
        monitor = ImageKitVideoAnalytics.monitor(
            playerLayer: playerLayer,
            imagekitId: settings.imagekitId,
            config: settings.config
        )
        if AVPictureInPictureController.isPictureInPictureSupported() {
            let controller = AVPictureInPictureController(playerLayer: playerLayer)
            controller?.canStartPictureInPictureAutomaticallyFromInline = true
            pictureInPicture = controller
        }
        player.play()
    }

    func togglePlayPause() {
        if player.timeControlStatus == .paused {
            wantsToPlay = true
            player.play()
        } else {
            wantsToPlay = false
            player.pause()
        }
    }

    func seek(by seconds: Double) {
        let target = max(0, player.currentTime().seconds + seconds)
        player.seek(to: CMTime(seconds: target, preferredTimescale: 600))
    }

    func startPictureInPicture() {
        pictureInPicture?.startPictureInPicture()
    }

    func reportTestError() {
        monitor?.reportError(ImageKitVideoAnalytics.ErrorInfo(code: "demo_error", message: "Reported from the demo app"))
    }

    func end() {
        resumeTimer?.invalidate()
        resumeTimer = nil
        pictureInPicture?.stopPictureInPicture()
        monitor?.dispose()
        player.pause()
        player.replaceCurrentItem(with: nil)
    }
}
