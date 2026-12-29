package com.maildock.android.ui

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.maildock.android.ui.screens.AccountEditScreen
import com.maildock.android.ui.screens.AccountsScreen
import com.maildock.android.ui.screens.InboxScreen
import com.maildock.android.ui.screens.MessageDetailScreen
import com.maildock.android.ui.screens.OtpFeedScreen
import com.maildock.android.ui.screens.PushSettingsScreen
import com.maildock.android.ui.screens.SettingsScreen
import com.maildock.android.ui.screens.SyncProxySettingsScreen
import com.maildock.android.ui.screens.TransferScreen
import com.maildock.android.ui.theme.MailDockTheme
import kotlinx.coroutines.flow.StateFlow
import uniffi.maildock_uniffi.FfiThemeMode

object Routes {
    const val INBOX = "inbox"
    const val OTP = "otp"
    const val SETTINGS = "settings"
    const val MESSAGE_DETAIL = "message/{messageId}"
    const val ACCOUNTS = "accounts"
    const val ACCOUNT_EDIT_NEW = "account_edit"
    const val ACCOUNT_EDIT = "account_edit/{accountId}"
    const val TRANSFER = "transfer"
    const val PUSH = "push"
    const val SYNC_PROXY = "sync_proxy"

    fun messageDetail(messageId: String) = "message/${Uri.encode(messageId)}"
    fun accountEdit(accountId: String?) =
        if (accountId.isNullOrBlank()) ACCOUNT_EDIT_NEW else "account_edit/${Uri.encode(accountId)}"
}

private data class TopTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val TopTabs = listOf(
    TopTab(Routes.INBOX, "收件箱", Icons.Filled.Inbox, Icons.Outlined.Inbox),
    TopTab(Routes.OTP, "验证码", Icons.Filled.Key, Icons.Outlined.Key),
    TopTab(Routes.SETTINGS, "设置", Icons.Filled.Settings, Icons.Outlined.Settings),
)

@Composable
fun MailDockApp(
    viewModel: MailDockViewModel,
    deepLinkMessageId: StateFlow<String?>,
    onConsumeDeepLink: () -> Unit,
) {
    val settings by viewModel.settings.collectAsState()
    val globalCounts by viewModel.globalFolderCounts.collectAsState()
    val pendingMessageId by deepLinkMessageId.collectAsState()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.snackbar.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(pendingMessageId) {
        val targetId = pendingMessageId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        onConsumeDeepLink()
        navController.navigate(Routes.messageDetail(targetId)) {
            launchSingleTop = true
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute in TopTabs.map { it.route }
    val inboxUnread = globalCounts?.inboxUnread?.toInt() ?: 0

    MailDockTheme(themeMode = settings?.theme ?: FfiThemeMode.SYSTEM) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (showBottomBar) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        TopTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    if (!selected) {
                                        navController.navigate(tab.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                icon = {
                                    if (tab.route == Routes.INBOX && inboxUnread > 0) {
                                        BadgedBox(
                                            badge = {
                                                Badge {
                                                    Text(if (inboxUnread > 99) "99+" else "$inboxUnread")
                                                }
                                            },
                                        ) {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = tab.label,
                                            )
                                        }
                                    } else {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label,
                                        )
                                    }
                                },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(Modifier.padding(innerPadding)) {
                NavHost(
                    navController = navController,
                    startDestination = Routes.INBOX,
                ) {
                    composable(Routes.INBOX) {
                        InboxScreen(
                            viewModel = viewModel,
                            onOpenMessage = { id -> navController.navigate(Routes.messageDetail(id)) },
                            onOpenScanTransfer = { navController.navigate(Routes.TRANSFER) },
                            onOpenAddAccount = { navController.navigate(Routes.ACCOUNT_EDIT_NEW) },
                            onOpenEditAccount = { accountId -> navController.navigate(Routes.accountEdit(accountId)) },
                        )
                    }
                    composable(Routes.OTP) {
                        OtpFeedScreen(
                            viewModel = viewModel,
                            onOpenMessage = { id -> navController.navigate(Routes.messageDetail(id)) },
                            onOpenScanTransfer = { navController.navigate(Routes.TRANSFER) },
                            onOpenAddAccount = { navController.navigate(Routes.ACCOUNT_EDIT_NEW) },
                        )
                    }
                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            viewModel = viewModel,
                            onOpenAccounts = { navController.navigate(Routes.ACCOUNTS) },
                            onOpenTransfer = { navController.navigate(Routes.TRANSFER) },
                            onOpenPush = { navController.navigate(Routes.PUSH) },
                            onOpenSyncProxy = { navController.navigate(Routes.SYNC_PROXY) },
                        )
                    }
                    composable(
                        route = Routes.MESSAGE_DETAIL,
                        arguments = listOf(navArgument("messageId") { type = NavType.StringType }),
                    ) { entry ->
                        val messageId = entry.arguments?.getString("messageId").orEmpty()
                        MessageDetailScreen(
                            messageId = messageId,
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(Routes.ACCOUNTS) {
                        AccountsScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                            onAddAccount = { navController.navigate(Routes.ACCOUNT_EDIT_NEW) },
                            onEditAccount = { id -> navController.navigate(Routes.accountEdit(id)) },
                        )
                    }
                    composable(Routes.ACCOUNT_EDIT_NEW) {
                        AccountEditScreen(
                            accountId = null,
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(
                        route = Routes.ACCOUNT_EDIT,
                        arguments = listOf(navArgument("accountId") { type = NavType.StringType }),
                    ) { entry ->
                        val accountId = entry.arguments?.getString("accountId")
                        AccountEditScreen(
                            accountId = accountId,
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(Routes.TRANSFER) {
                        TransferScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(Routes.PUSH) {
                        PushSettingsScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(Routes.SYNC_PROXY) {
                        SyncProxySettingsScreen(
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
            }
        }
    }
}
