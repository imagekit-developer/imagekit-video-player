import XCTest
@testable import ImageKitVideoAnalyticsCore

@MainActor
private final class ManualClock: AnalyticsClock {
    func now() -> Double { 1_767_225_600_123.7 }
    func monotonicNow() -> Double { 0 }
    func schedule(_ fn: @escaping @MainActor () -> Void, delayMs: Double) -> @MainActor () -> Void { {} }
}

@MainActor
private final class Recorder: AnalyticsTransport {
    let supportsCompression = true
    var sent: [IKAnalyticsIngestRequestV1] = []
    func send(
        _ request: IKAnalyticsIngestRequestV1,
        options: AnalyticsSendOptions,
        completion: @escaping @MainActor (Result<SentBeacon, any Error>) -> Void
    ) {
        sent.append(request)
    }
}

@MainActor
final class BatchQueueTests: XCTestCase {
    private func context() -> IKAnalyticsClientContext {
        IKAnalyticsClientContext(
            imagekitId: "ik1", sessionId: "s1", playerInstanceId: "p1", userId: nil, pageUrl: "",
            deviceDisplayWidth: 390, deviceDisplayHeight: 844, deviceDisplayDpr: 3, userAgent: "ua",
            sessionStartDate: "2026-01-01", sessionStartTimeIso: nil, playerSoftware: nil, playerSoftwareVersion: nil,
            imagekitPlugin: nil, imagekitPluginVersion: nil, customDimensions: nil, webdriver: nil
        )
    }

    private func queue(_ transport: Recorder) -> BatchQueue {
        BatchQueue(BatchQueueOptions(
            ingestUrl: analyticsIngestUrl,
            flushIntervalMs: analyticsFlushIntervalMs,
            maxBatchSize: analyticsMaxBatchSize,
            transport: transport,
            debugLog: { _, _ in },
            clock: ManualClock()
        ))
    }

    /// 1000 `é`: 1000 UTF-16 code units but 2000 UTF-8 bytes.
    private func wideRow() -> [Any] {
        [0, 1, "e", "timeupdate", NSNull(), 0, "p1", String(repeating: "é", count: 1000)]
    }

    func testBatchSizeCountsUtf8Bytes() throws {
        let transport = Recorder()
        let q = queue(transport)
        let ctx = context()
        try q.push(wideRow(), ctx)
        try q.push(wideRow(), ctx)
        XCTAssertEqual(transport.sent.count, 0)
        try q.push(wideRow(), ctx)
        XCTAssertEqual(transport.sent.map(\.r), ["size_limit"])
        XCTAssertEqual(transport.sent[0].e.count, 3)
    }

    func testEnvelopeSentAtIsWholeMs() throws {
        let transport = Recorder()
        let q = queue(transport)
        try q.push(wideRow(), context())
        q.flush(.manual)
        XCTAssertEqual(try jsonStringify([transport.sent[0].t]), "[1767225600123]")
    }
}
