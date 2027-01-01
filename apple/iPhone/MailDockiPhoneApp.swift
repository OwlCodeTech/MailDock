import SwiftUI

@main
struct MailDockiPhoneApp: App {
    @StateObject private var store = MailDockStore.live()

    var body: some Scene {
        WindowGroup {
            NavigationStack {
                VStack(spacing: 12) {
                    Image(systemName: "envelope.badge.shield.half.filled")
                        .font(.system(size: 40))
                        .foregroundStyle(.secondary)
                    Text("MailDock iPhone")
                        .font(.title2.weight(.semibold))
                    Text("已连接 \(store.accounts.count) 个邮箱 · 未读 \(store.globalFolderCounts.allUnread)")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                .navigationTitle("MailDock")
            }
            .preferredColorScheme(preferredColorScheme(for: store.settings?.theme))
            .task {
                await store.loadInitial()
            }
        }
    }
}
