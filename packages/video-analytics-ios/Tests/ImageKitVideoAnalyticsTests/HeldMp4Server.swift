#if os(iOS)
import Foundation
import Network

/// Serves the first bytes of an mp4 over local HTTP with byte ranges, claiming the file's full size.
/// Bytes from `holdFrom` on wait for `release()`, so playback stalls when it reaches them; bytes past
/// the prefix never come.
final class HeldMp4Server: @unchecked Sendable {
    private let prefix: Data
    private let size: Int
    private let holdFrom: Int
    private let listener: NWListener
    private let queue = DispatchQueue(label: "HeldMp4Server")
    private var released = false
    private var held: [() -> Void] = []
    private var connections: [NWConnection] = []

    /// Fetches the first `prefixBytes` of `source` and starts listening on a free local port.
    init(source: URL, prefixBytes: Int, holdFrom: Int) throws {
        var request = URLRequest(url: source)
        request.setValue("bytes=0-\(prefixBytes - 1)", forHTTPHeaderField: "Range")
        let (data, response) = try Self.fetch(request)
        guard let range = response.value(forHTTPHeaderField: "Content-Range"),
              let total = range.split(separator: "/").last.flatMap({ Int($0) }),
              data.count > 8, data[4..<8] == Data("ftyp".utf8)
        else { throw URLError(.badServerResponse) }
        prefix = data
        size = total
        self.holdFrom = holdFrom
        listener = try NWListener(using: .tcp, on: .any)
        let ready = DispatchSemaphore(value: 0)
        listener.stateUpdateHandler = { if case .ready = $0 { ready.signal() } }
        listener.newConnectionHandler = { [weak self] in self?.accept($0) }
        listener.start(queue: queue)
        guard ready.wait(timeout: .now() + 5) == .success else { throw URLError(.cannotConnectToHost) }
    }

    var url: URL {
        URL(string: "http://127.0.0.1:\(listener.port?.rawValue ?? 0)/video.mp4")!
    }

    func release() {
        queue.async {
            self.released = true
            self.held.forEach { $0() }
            self.held = []
        }
    }

    func stop() {
        queue.sync {
            listener.cancel()
            connections.forEach { $0.cancel() }
            connections = []
            held = []
        }
    }

    private static func fetch(_ request: URLRequest) throws -> (Data, HTTPURLResponse) {
        let done = DispatchSemaphore(value: 0)
        nonisolated(unsafe) var result: Result<(Data, HTTPURLResponse), any Error> = .failure(URLError(.unknown))
        URLSession.shared.dataTask(with: request) { data, response, error in
            if let data, let response = response as? HTTPURLResponse {
                result = .success((data, response))
            } else {
                result = .failure(error ?? URLError(.badServerResponse))
            }
            done.signal()
        }.resume()
        _ = done.wait(timeout: .now() + 60)
        return try result.get()
    }

    private func accept(_ connection: NWConnection) {
        connections.append(connection)
        connection.start(queue: queue)
        readRequest(connection, Data())
    }

    private func readRequest(_ connection: NWConnection, _ buffer: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 16384) { [weak self] data, _, isComplete, error in
            guard let self, error == nil else { return connection.cancel() }
            let buffer = buffer + (data ?? Data())
            guard let head = String(data: buffer, encoding: .utf8), head.contains("\r\n\r\n") else {
                return isComplete ? connection.cancel() : self.readRequest(connection, buffer)
            }
            self.respond(connection, head)
        }
    }

    private func respond(_ connection: NWConnection, _ head: String) {
        var start = 0
        var end = size - 1
        var partial = false
        let rangeLine = head.split(separator: "\r\n").first { $0.lowercased().hasPrefix("range: bytes=") }
        if let rangeLine {
            let spec = rangeLine.split(separator: "=", maxSplits: 1)[1].split(separator: "-", omittingEmptySubsequences: false)
            start = Int(spec[0]) ?? 0
            end = min(Int(spec[1]) ?? size - 1, size - 1)
            partial = true
        }
        var header = partial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n"
        header += "Content-Type: video/mp4\r\nAccept-Ranges: bytes\r\nConnection: close\r\n"
        header += "Content-Length: \(end - start + 1)\r\n"
        if partial { header += "Content-Range: bytes \(start)-\(end)/\(size)\r\n" }
        header += "\r\n"
        connection.send(content: header.data(using: .utf8), completion: .contentProcessed { [weak self] error in
            guard error == nil else { return connection.cancel() }
            self?.sendBody(connection, from: start, to: end)
        })
    }

    private func sendBody(_ connection: NWConnection, from: Int, to end: Int) {
        guard from <= end else { return connection.cancel() }
        if from >= prefix.count { return }
        if from >= holdFrom, !released {
            held.append { [weak self] in self?.sendBody(connection, from: from, to: end) }
            return
        }
        let limit = released ? prefix.count : holdFrom
        let chunkEnd = min(end + 1, limit, from + 65536)
        connection.send(content: prefix.subdata(in: from..<chunkEnd), completion: .contentProcessed { [weak self] error in
            guard error == nil else { return connection.cancel() }
            self?.sendBody(connection, from: chunkEnd, to: end)
        })
    }
}
#endif
