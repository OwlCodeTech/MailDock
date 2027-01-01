import SwiftUI

@main
struct MailDockiPadApp: App {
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
            .preferredColorScheme(preferredColorScheme(for: store.settings?.theme))
            .task {
                await store.loadInitial()
            }
        }
    }
}
