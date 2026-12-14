//
//  ContentView.swift
//  mdns — shared SwiftUI sample for iOS and macOS.
//
//  Browses a few common service types through MdnsKit (dns_sd underneath) and
//  lists what resolves. SKIE bridges `services` (a Kotlin StateFlow) to an
//  AsyncSequence and `browse` (a suspend function) to async/await.
//
//  Every browsed type must also be listed under NSBonjourServices in the app's
//  Info.plist (see project.yml) — otherwise dns_sd reports PolicyDenied.
//

import SwiftUI
import MdnsKit

struct ContentView: View {
    @State private var services: [DiscoveredService] = []
    @State private var error: String?

    private static let types: Set<ServiceType> = [
        ServiceType(name: "_airplay", transport: ServiceTransport.Tcp.shared),
        ServiceType(name: "_companion-link", transport: ServiceTransport.Tcp.shared),
        ServiceType(name: "_googlecast", transport: ServiceTransport.Tcp.shared),
        ServiceType(name: "_hap", transport: ServiceTransport.Tcp.shared),
    ]

    var body: some View {
        NavigationStack {
            List(services, id: \.key) { service in
                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Text(service.name).font(.headline)
                        if service.availability != .available {
                            Text(service.availability.name.lowercased()).font(.caption).foregroundStyle(.orange)
                        }
                    }
                    Text("\(service.type.description()) \(service.preferredAddress):\(service.port)")
                        .font(.subheadline)
                    Text(service.txt.map { "\($0.key)=\($0.value)" }.sorted().joined(separator: " "))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
            }
            .navigationTitle("\(services.count) services")
            .overlay {
                if let error { Text(error).foregroundStyle(.red).padding() }
            }
        }
        .task { await browse() }
    }

    private func browse() async {
        do {
            // Only other devices (not this Mac's own AirPlay receiver), and keep
            // services listed through short advertising gaps; they show as
            // stale until they're back or the grace period runs out.
            let options = MdnsBrowserOptions.companion.withSeconds(
                minimumAvailability: .stale, graceSeconds: 60, retentionSeconds: 1800, excludeThisDevice: true, bindInterface: nil)
            let browser = try Mdns.shared.createBrowser(options: options)
            defer { browser.close() }
            try await browser.browse(types: Self.types, timeout: nil).get()
            for await snapshot in browser.services {
                services = snapshot.values.sorted { $0.name < $1.name }
            }
        } catch {
            self.error = error.localizedDescription
        }
    }
}

#Preview {
    ContentView()
}
