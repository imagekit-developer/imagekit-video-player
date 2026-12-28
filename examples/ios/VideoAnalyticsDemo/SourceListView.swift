import SwiftUI

struct SourceListView: View {
    @AppStorage(SettingsKey.integration) private var integration = Integration.playerViewController
    @AppStorage(SettingsKey.environment) private var environment = IngestEnvironment.production
    @AppStorage(SettingsKey.customIngestUrl) private var customIngestUrl = ""
    @AppStorage(SettingsKey.imagekitId) private var imagekitId = "your_imagekit_id"
    @State private var customUrl = ""
    @State private var autoplay = VideoSource.autoplay

    var body: some View {
        NavigationView {
            List {
                Section {
                    Picker("Integration", selection: $integration) {
                        ForEach(Integration.allCases) { Text($0.title).tag($0) }
                    }
                    .pickerStyle(.segmented)
                } header: {
                    Text("Integration")
                }

                Section {
                    ForEach(VideoSource.presets) { source in
                        NavigationLink {
                            PlayerScreen(source: source, integration: integration)
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(source.title)
                                Text(source.subtitle).font(.caption).foregroundColor(.secondary)
                            }
                        }
                    }
                    TextField("https://…/video.m3u8", text: $customUrl)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                    if let source = VideoSource.custom(customUrl) {
                        NavigationLink("Play custom URL") {
                            PlayerScreen(source: source, integration: integration)
                        }
                    } else {
                        Text("Play custom URL").foregroundColor(.secondary)
                    }
                } header: {
                    Text("Sources")
                }

                Section {
                    NavigationLink("Settings") { SettingsView() }
                    NavigationLink("Event log") { EventLogView().navigationTitle("Event log") }
                } footer: {
                    Text("Sending as \(imagekitId.isEmpty ? "(no ImageKit id)" : imagekitId) to \(destination)")
                }
            }
            .navigationTitle("IK Video Analytics")
            .background(autoplayLink)
        }
        .navigationViewStyle(.stack)
    }

    private var autoplayLink: some View {
        NavigationLink(
            isActive: Binding(get: { autoplay != nil }, set: { if !$0 { autoplay = nil } })
        ) {
            if let autoplay {
                PlayerScreen(source: autoplay, integration: integration)
            }
        } label: {
            EmptyView()
        }
        .hidden()
    }

    private var destination: String {
        DemoSettings(
            imagekitId: imagekitId,
            environment: environment,
            customIngestUrl: customIngestUrl,
            userId: "",
            debug: true
        ).ingestDescription
    }
}
