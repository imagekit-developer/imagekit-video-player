import SwiftUI

struct SettingsView: View {
    @AppStorage(SettingsKey.imagekitId) private var imagekitId = "your_imagekit_id"
    @AppStorage(SettingsKey.environment) private var environment = IngestEnvironment.production
    @AppStorage(SettingsKey.customIngestUrl) private var customIngestUrl = ""
    @AppStorage(SettingsKey.userId) private var userId = ""
    @AppStorage(SettingsKey.debug) private var debug = true

    var body: some View {
        Form {
            Section {
                TextField("ImageKit id", text: $imagekitId)
                    .textInputAutocapitalization(.never)
                    .disableAutocorrection(true)
            } header: {
                Text("ImageKit id")
            }

            Section {
                Picker("Environment", selection: $environment) {
                    ForEach(IngestEnvironment.allCases) { Text($0.title).tag($0) }
                }
                .pickerStyle(.segmented)
                if environment == .custom {
                    TextField("http://127.0.0.1:8787/b", text: $customIngestUrl)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                }
            } header: {
                Text("Ingest")
            } footer: {
                Text("Beacons go to \(current.ingestDescription).")
            }

            Section {
                TextField("Optional", text: $userId)
                    .textInputAutocapitalization(.never)
                    .disableAutocorrection(true)
            } header: {
                Text("User id")
            }

            Section {
                ForEach(customDimensionSlots, id: \.self) { CustomDimensionField(slot: $0) }
            } header: {
                Text("Custom dimensions")
            } footer: {
                Text("Sent with every event; empty slots are left out. A slot must be registered in the dashboard (Settings → Custom dimensions) for its values to be kept.")
            }

            Section {
                Toggle("Debug logging", isOn: $debug)
            } footer: {
                Text("Every event and beacon is logged and shown in the event log.")
            }

            Section {
                Text("Changes apply to the next video you open.").foregroundColor(.secondary)
            }
        }
        .navigationTitle("Settings")
    }

    private var current: DemoSettings {
        DemoSettings(
            imagekitId: imagekitId,
            environment: environment,
            customIngestUrl: customIngestUrl,
            userId: userId,
            debug: debug
        )
    }
}

private struct CustomDimensionField: View {
    let slot: Int
    @AppStorage private var value: String

    init(slot: Int) {
        self.slot = slot
        _value = AppStorage(wrappedValue: "", SettingsKey.customDimension(slot))
    }

    var body: some View {
        HStack {
            Text(SettingsKey.customDimension(slot)).font(.system(.body, design: .monospaced)).foregroundColor(.secondary)
            TextField("Value", text: $value)
                .textInputAutocapitalization(.never)
                .disableAutocorrection(true)
        }
    }
}
