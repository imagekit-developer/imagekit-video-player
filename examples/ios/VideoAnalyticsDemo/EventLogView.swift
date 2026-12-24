import SwiftUI

struct EventLogView: View {
    @EnvironmentObject private var log: EventLog
    @State private var expanded: Set<Int> = []

    private static let timeFormat: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss.SSS"
        return formatter
    }()

    var body: some View {
        ScrollViewReader { proxy in
            List {
                if log.entries.isEmpty {
                    Text("No SDK logs yet. Play a video; with debug logging on, every event and beacon appears here.")
                        .font(.footnote)
                        .foregroundColor(.secondary)
                }
                ForEach(log.entries) { entry in
                    row(entry)
                        .id(entry.id)
                        .listRowInsets(EdgeInsets(top: 3, leading: 12, bottom: 3, trailing: 12))
                        .contentShape(Rectangle())
                        .onTapGesture { toggle(entry.id) }
                }
            }
            .listStyle(.plain)
            .environment(\.defaultMinListRowHeight, 20)
            .onChange(of: log.entries.last?.id) { id in
                if let id { proxy.scrollTo(id, anchor: .bottom) }
            }
        }
        .toolbar {
            ToolbarItem(placement: .bottomBar) {
                Button("Clear log") { log.clear() }
            }
        }
    }

    private func row(_ entry: EventLog.Entry) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline) {
                Text(Self.timeFormat.string(from: entry.date)).foregroundColor(.secondary)
                Text(entry.summary)
                    .foregroundColor(color(entry.kind))
                    .fontWeight(entry.kind == .event ? .semibold : .regular)
            }
            if expanded.contains(entry.id), let detail = entry.detail {
                Text(detail).foregroundColor(.secondary).textSelection(.enabled)
            }
        }
        .font(.system(.caption2, design: .monospaced))
    }

    private func color(_ kind: EventLog.Entry.Kind) -> Color {
        switch kind {
        case .event: .primary
        case .beacon: .blue
        case .warning: .orange
        case .other: .secondary
        }
    }

    private func toggle(_ id: Int) {
        if expanded.contains(id) {
            expanded.remove(id)
        } else {
            expanded.insert(id)
        }
    }
}
