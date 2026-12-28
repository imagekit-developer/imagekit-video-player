import SwiftUI

struct PlayerScreen: View {
    let source: VideoSource
    let integration: Integration
    @StateObject private var session: PlaybackSession

    init(source: VideoSource, integration: Integration) {
        self.source = source
        self.integration = integration
        _session = StateObject(wrappedValue: PlaybackSession(url: source.url))
    }

    var body: some View {
        VStack(spacing: 0) {
            player
                .aspectRatio(16 / 9, contentMode: .fit)
                .background(Color.black)
            if integration == .playerLayer {
                layerControls
            }
            Text("\(integration.title) → \(session.settings.ingestDescription)")
                .font(.caption2)
                .foregroundColor(.secondary)
                .lineLimit(1)
                .truncationMode(.middle)
                .padding(.horizontal)
                .padding(.vertical, 6)
            Divider()
            EventLogView()
        }
        .navigationTitle(source.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                Button("Report error") { session.reportTestError() }
            }
        }
        .onDisappear { session.end() }
    }

    @ViewBuilder
    private var player: some View {
        switch integration {
        case .playerViewController:
            PlayerViewControllerView(session: session)
        case .playerLayer:
            PlayerLayerView(session: session)
        }
    }

    private var layerControls: some View {
        HStack(spacing: 32) {
            Button { session.seek(by: -10) } label: { Image(systemName: "gobackward.10") }
            Button { session.togglePlayPause() } label: { Image(systemName: "playpause.fill") }
            Button { session.seek(by: 10) } label: { Image(systemName: "goforward.10") }
            Button { session.startPictureInPicture() } label: { Image(systemName: "pip.enter") }
        }
        .font(.title2)
        .padding(.top, 10)
    }
}
