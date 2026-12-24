import AVFoundation
import SwiftUI

@main
struct VideoAnalyticsDemoApp: App {
    @StateObject private var eventLog = EventLog()

    init() {
        DemoSettings.registerDefaults()
        // `.playback` keeps audio going in the background and enables Picture in Picture.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
    }

    var body: some Scene {
        WindowGroup {
            SourceListView()
                .environmentObject(eventLog)
                .onAppear { eventLog.start() }
        }
    }
}
