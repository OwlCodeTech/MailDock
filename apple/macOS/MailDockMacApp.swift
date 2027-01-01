import SwiftUI

@main
struct MailDockMacApp: App {
    @StateObject private var store = MailDockStore.live()

    var body: some Scene {
        WindowGroup {
            NavigationSplitView {
                List(FfiFolderKind.allCases) { folder in
                    Label(folderLabel(folder), systemImage: folderSystemImage(folder))
                }
                .navigationTitle("MailDock")
            } detail: {
                MessageDetailView(
                    store: store,
                    onReply: { _ in },
                    onReplyAll: { _ in },
                    onForward: { _ in }
                )
            }
            .frame(minWidth: 900, minHeight: 600)
            .preferredColorScheme(preferredColorScheme(for: store.settings?.theme))
            .task {
                await store.loadInitial()
            }
        }
    }
}
