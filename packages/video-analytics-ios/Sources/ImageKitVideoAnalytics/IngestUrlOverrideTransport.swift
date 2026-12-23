import Foundation
import ImageKitVideoAnalyticsCore

/// Sends to `ingestUrl` instead of the core's endpoint (`Config.ingestUrl`).
@MainActor
final class IngestUrlOverrideTransport: AnalyticsTransport {
    private let inner: any AnalyticsTransport
    private let ingestUrl: String

    init(_ inner: any AnalyticsTransport, ingestUrl: URL) {
        self.inner = inner
        self.ingestUrl = ingestUrl.absoluteString
    }

    var supportsCompression: Bool {
        inner.supportsCompression
    }

    func send(
        _ request: IKAnalyticsIngestRequestV1,
        options: AnalyticsSendOptions,
        completion: @escaping @MainActor (Result<SentBeacon, any Error>) -> Void
    ) {
        var options = options
        options.ingestUrl = ingestUrl
        inner.send(request, options: options, completion: completion)
    }
}
