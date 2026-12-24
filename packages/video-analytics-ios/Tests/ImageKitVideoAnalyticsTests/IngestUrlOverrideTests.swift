import Foundation
import ImageKitVideoAnalyticsCore
import XCTest
@_spi(Internal) @testable import ImageKitVideoAnalytics
#if os(iOS)
import AVFoundation
#endif

@MainActor
private final class OptionsCapturingTransport: AnalyticsTransport {
    var ingestUrls: [String] = []

    var supportsCompression: Bool {
        true
    }

    func send(
        _ request: IKAnalyticsIngestRequestV1,
        options: AnalyticsSendOptions,
        completion: @escaping @MainActor (Result<SentBeacon, any Error>) -> Void
    ) {
        ingestUrls.append(options.ingestUrl)
        completion(.success(SentBeacon(jsonBytes: 1, urlBytes: 2, gzipped: true)))
    }
}

private let customIngestUrl = URL(string: "https://ingest.example.com/b")!

@MainActor
final class IngestUrlOverrideTests: XCTestCase {
    private func request() -> IKAnalyticsIngestRequestV1 {
        let context = IKAnalyticsClientContext(
            imagekitId: "test",
            sessionId: "s",
            playerInstanceId: "p",
            userId: nil,
            pageUrl: "",
            deviceDisplayWidth: 1,
            deviceDisplayHeight: 1,
            deviceDisplayDpr: 1,
            userAgent: "ua",
            sessionStartDate: "2026-01-01",
            sessionStartTimeIso: "2026-01-01T00:00:00.000Z",
            playerSoftware: "AVPlayer",
            playerSoftwareVersion: "1",
            imagekitPlugin: "test",
            imagekitPluginVersion: "1",
            customDimensions: nil,
            webdriver: nil
        )
        return buildIngestRequestV1(context, [], .manual, 0)
    }

    func testOverrideReplacesTheIngestUrl() {
        let inner = OptionsCapturingTransport()
        let transport = IngestUrlOverrideTransport(inner, ingestUrl: customIngestUrl)
        var result: Result<SentBeacon, any Error>?
        transport.send(request(), options: AnalyticsSendOptions(ingestUrl: analyticsIngestUrl)) { result = $0 }

        XCTAssertEqual(inner.ingestUrls, [customIngestUrl.absoluteString])
        XCTAssertEqual(try result?.get().urlBytes, 2)
        XCTAssertTrue(transport.supportsCompression)
    }

    func testConfigDefaultsToProduction() {
        XCTAssertNil(ImageKitVideoAnalytics.Config().ingestUrl)
    }

    #if os(iOS)
    private func monitoredIngestUrls(_ config: ImageKitVideoAnalytics.Config) -> [String] {
        let transport = OptionsCapturingTransport()
        let monitor = ImageKitVideoAnalytics.monitor(
            player: AVPlayer(),
            surface: .size(CGSize(width: 100, height: 100)),
            imagekitId: "ios-sdk-test",
            config: config,
            platform: IOSPlatform(transport: transport)
        )
        monitor.dispose()
        return transport.ingestUrls
    }

    func testMonitorSendsToTheConfiguredIngestUrl() {
        var config = ImageKitVideoAnalytics.Config()
        config.ingestUrl = customIngestUrl
        let urls = monitoredIngestUrls(config)
        XCTAssertFalse(urls.isEmpty)
        XCTAssertTrue(urls.allSatisfy { $0 == customIngestUrl.absoluteString }, "\(urls)")
    }

    func testMonitorSendsToProductionByDefault() {
        let urls = monitoredIngestUrls(ImageKitVideoAnalytics.Config())
        XCTAssertFalse(urls.isEmpty)
        XCTAssertTrue(urls.allSatisfy { $0 == analyticsIngestUrl }, "\(urls)")
    }
    #endif
}
