import Foundation
@_spi(Internal) import ImageKitVideoAnalytics

enum IngestEnvironment: String, CaseIterable, Identifiable {
    case production
    case custom

    var id: String { rawValue }

    var title: String {
        switch self {
        case .production: "Production"
        case .custom: "Custom"
        }
    }
}

enum Integration: String, CaseIterable, Identifiable {
    case playerViewController
    case playerLayer

    var id: String { rawValue }

    var title: String {
        switch self {
        case .playerViewController: "AVPlayerViewController"
        case .playerLayer: "AVPlayerLayer"
        }
    }
}

enum SettingsKey {
    static let imagekitId = "imagekitId"
    static let environment = "ingestEnvironment"
    static let customIngestUrl = "customIngestUrl"
    static let userId = "userId"
    static let debug = "debug"
    static let integration = "integration"

    static func customDimension(_ slot: Int) -> String { "cd_\(slot)" }
}

/// Slots the ImageKit dashboard allows; each must be registered there before its values are kept.
let customDimensionSlots = 1...10

let productionIngestDescription = "https://edge.vexio.io/b"

/// Read once per playback, so a change applies from the next video opened.
struct DemoSettings {
    var imagekitId: String
    var environment: IngestEnvironment
    var customIngestUrl: String
    var userId: String
    var debug: Bool
    var customDimensions: [String: String] = [:]

    static func registerDefaults() {
        UserDefaults.standard.register(defaults: [
            SettingsKey.imagekitId: "your_imagekit_id",
            SettingsKey.environment: IngestEnvironment.production.rawValue,
            SettingsKey.customIngestUrl: "",
            SettingsKey.userId: "",
            SettingsKey.debug: true,
            SettingsKey.integration: Integration.playerViewController.rawValue,
        ])
    }

    static func current(_ defaults: UserDefaults = .standard) -> DemoSettings {
        DemoSettings(
            imagekitId: defaults.string(forKey: SettingsKey.imagekitId) ?? "",
            environment: IngestEnvironment(rawValue: defaults.string(forKey: SettingsKey.environment) ?? "") ?? .production,
            customIngestUrl: defaults.string(forKey: SettingsKey.customIngestUrl) ?? "",
            userId: defaults.string(forKey: SettingsKey.userId) ?? "",
            debug: defaults.bool(forKey: SettingsKey.debug),
            customDimensions: customDimensionSlots.reduce(into: [:]) { dims, slot in
                let key = SettingsKey.customDimension(slot)
                let value = (defaults.string(forKey: key) ?? "").trimmingCharacters(in: .whitespaces)
                if !value.isEmpty { dims[key] = value }
            }
        )
    }

    /// `nil` sends to production, the SDK's default.
    var ingestUrl: URL? {
        switch environment {
        case .production:
            return nil
        case .custom:
            guard let url = URL(string: customIngestUrl.trimmingCharacters(in: .whitespaces)),
                  url.scheme == "http" || url.scheme == "https",
                  url.host != nil else { return nil }
            return url
        }
    }

    var ingestDescription: String {
        ingestUrl?.absoluteString ?? productionIngestDescription
    }

    var config: ImageKitVideoAnalytics.Config {
        let trimmedUserId = userId.trimmingCharacters(in: .whitespaces)
        var config = ImageKitVideoAnalytics.Config(userId: trimmedUserId.isEmpty ? nil : trimmedUserId, debug: debug)
        config.ingestUrl = ingestUrl
        if !customDimensions.isEmpty { config.customDimensions = customDimensions }
        return config
    }
}
