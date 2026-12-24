import Foundation
import OSLog

/// What the SDK logs (events and beacons with `Config.debug`, warnings always), read back from this
/// process's unified log: the SDK has no logging callback, and the log is where it writes.
@MainActor
final class EventLog: ObservableObject {
    struct Entry: Identifiable, Sendable {
        enum Kind: Sendable {
            case event
            case beacon
            case warning
            case other
        }

        let id: Int
        let date: Date
        let kind: Kind
        let summary: String
        let detail: String?
    }

    private struct RawEntry: Sendable {
        let date: Date
        let message: String
        let isWarning: Bool
    }

    nonisolated static let sdkSubsystem = "io.imagekit.video-analytics"
    private static let maxEntries = 1000

    @Published private(set) var entries: [Entry] = []
    private var lastDate = Date()
    private var nextId = 0
    private var reading = false
    private var timer: Timer?

    func start() {
        guard timer == nil else { return }
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.poll() }
        }
    }

    func clear() {
        entries.removeAll()
    }

    private func poll() {
        guard !reading else { return }
        reading = true
        let since = lastDate
        Task {
            let raw = await Task.detached(priority: .utility) { Self.read(since: since) }.value
            append(raw)
            reading = false
        }
    }

    private func append(_ raw: [RawEntry]) {
        guard let last = raw.last else { return }
        lastDate = last.date
        for item in raw {
            entries.append(Self.parse(item, id: nextId))
            nextId += 1
        }
        if entries.count > Self.maxEntries {
            entries.removeFirst(entries.count - Self.maxEntries)
        }
    }

    nonisolated private static func read(since: Date) -> [RawEntry] {
        do {
            let store = try OSLogStore(scope: .currentProcessIdentifier)
            let predicate = NSPredicate(format: "subsystem == %@", sdkSubsystem)
            return try store.getEntries(at: store.position(date: since), matching: predicate)
                .compactMap { $0 as? OSLogEntryLog }
                .filter { $0.date > since }
                .map { RawEntry(date: $0.date, message: $0.composedMessage, isWarning: $0.level == .error || $0.level == .fault) }
        } catch {
            return []
        }
    }

    private static func parse(_ raw: RawEntry, id: Int) -> Entry {
        var text = raw.message
        if text.hasPrefix("[IK Analytics] ") { text.removeFirst("[IK Analytics] ".count) }
        if raw.isWarning {
            return Entry(id: id, date: raw.date, kind: .warning, summary: text, detail: nil)
        }
        if text.hasPrefix("event ") {
            let parts = text.split(separator: " ", maxSplits: 2)
            let name = parts.count > 1 ? String(parts[1]) : text
            return Entry(id: id, date: raw.date, kind: .event, summary: name, detail: parts.count > 2 ? fields(String(parts[2])) : nil)
        }
        if text.hasPrefix("beacon ") {
            return Entry(id: id, date: raw.date, kind: .beacon, summary: text, detail: nil)
        }
        return Entry(id: id, date: raw.date, kind: .other, summary: text, detail: nil)
    }

    /// The set fields of an event's `String(describing:)` dump, one `name: value` per line.
    private static func fields(_ dump: String) -> String {
        let pattern = #"(\w+): Optional\(((?:[^()]|\([^()]*\))*)\)"#
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return dump }
        let range = NSRange(dump.startIndex..., in: dump)
        let lines = regex.matches(in: dump, range: range).compactMap { match -> String? in
            guard let name = Range(match.range(at: 1), in: dump), let value = Range(match.range(at: 2), in: dump) else {
                return nil
            }
            return "\(dump[name]): \(dump[value])"
        }
        return lines.isEmpty ? dump : lines.joined(separator: "\n")
    }
}
