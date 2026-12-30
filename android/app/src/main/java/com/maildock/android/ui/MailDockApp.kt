package com.maildock.android.ui

import android.net.Uri
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.maildock.android.ui.components.LiquidGlassFloatingNavBar
import com.maildock.android.ui.components.LiquidGlassNavItem
import com.maildock.android.ui.components.LocalFloatingNavBarClearance
import com.maildock.android.ui.components.MailDockCompactRail
import com.maildock.android.ui.components.MailDockDrawerContent
import com.maildock.android.ui.screens.AccountEditScreen
import com.maildock.android.ui.screens.AccountVaultScreen
import com.maildock.android.ui.screens.AccountsScreen
import com.maildock.android.ui.screens.ComposeMode
import com.maildock.android.ui.screens.ComposeScreen
import com.maildock.android.ui.screens.FilesScreen
import com.maildock.android.ui.screens.InboxScreen
import com.maildock.android.ui.screens.MessageDetailScreen
import com.maildock.android.ui.screens.PushSettingsScreen
import com.maildock.android.ui.screens.SettingsScreen
import com.maildock.android.ui.screens.SyncProxySettingsScreen
import com.maildock.android.ui.screens.TransferScreen
import com.maildock.android.ui.theme.DEFAULT_ACCENT_COLOR_ID
import com.maildock.android.ui.theme.MailDockTheme
import com.maildock.android.ui.theme.MailDockThemeTokens
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import uniffi.maildock_uniffi.FfiProviderKind
import uniffi.maildock_uniffi.FfiThemeMode

object Routes {
    const val INBOX = "inbox"
    const val SETTINGS = "settings"
    const val MESSAGE_DETAIL = "message/{messageId}"
    const val ACCOUNTS = "accounts"
    const val ACCOUNT_EDIT_NEW = "account_edit?preset={preset}"
    const val ACCOUNT_EDIT = "account_edit/{accountId}"
    const val FILES = "files"
    const val ACCOUNT_VAULT = "account_vault/{accountId}"
    const val VAULT_ALL = "vault_all"
    const val TRANSFER = "transfer"
    const val PUSH = "push"
    const val SYNC_PROXY = "sync_proxy"
    const val COMPOSE = "compose?mode={mode}&sourceMessageId={sourceMessageId}"

    fun messageDetail(messageId: String) = "message/${Uri.encode(messageId)}"
    fun accountVault(accountId: String) = "account_vault/${Uri.encode(accountId)}"
    fun compose(mode: ComposeMode = ComposeMode.NEW, sourceMessageId: String? = null): String {
        val base = "compose?mode=${mode.name}"
        return if (sourceMessageId.isNullOrBlank()) base else "$base&sourceMessageId=${Uri.encode(sourceMessageId)}"
    }
    fun accountEditNew(preset: FfiProviderKind? = null) =
        if (preset == null) "account_edit" else "account_edit?preset=${preset.name}"

    fun accountEdit(accountId: String?) =
        if (accountId.isNullOrBlank()) accountEditNew() else "account_edit/${Uri.encode(accountId)}"
}

private data class BottomTabSpec(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

private val MobileBottomTabs = listOf(
    BottomTabSpec(Routes.INBOX, "收件箱", Icons.Filled.Inbox, Icons.Outlined.Inbox),
    BottomTabSpec(Routes.ACCOUNTS, "邮箱", Icons.Filled.AlternateEmail, Icons.Outlined.AlternateEmail),
    BottomTabSpec(Routes.FILES, "文件", Icons.Filled.Folder, Icons.Outlined.Folder),
    BottomTabSpec(Routes.TRANSFER, "扫码", Icons.Filled.QrCodeScanner, Icons.Outlined.QrCodeScanner),
    BottomTabSpec(Routes.SETTINGS, "设置", Icons.Filled.Settings, Icons.Outlined.Settings),
)

private val TopLevelTabRoutes = MobileBottomTabs.map { it.route }.toSet()

@Composable
fun MailDockApp(
    viewModel: MailDockViewModel,
    deepLinkMessageId: StateFlow<String?>,
    onConsumeDeepLink: () -> Unit,
) {
    val settings by viewModel.settings.collectAsState()
    val accounts by viewModel.accounts.collectAsState()
    val inboxState by viewModel.inboxState.collectAsState()
    val globalCounts by viewModel.globalFolderCounts.collectAsState()
    val isSyncing by viewModel.isSyncing.collectAsState()
    val syncingAccountIds by viewModel.syncingAccountIds.collectAsState()
    val mobilePrefs by viewModel.mobilePrefs.collectAsState()
    val pendingMessageId by deepLinkMessageId.collectAsState()

    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val isWideScreen = LocalConfiguration.current.screenWidthDp >= 600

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

    fun navigateToTopLevelTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun navigateToInboxIfNeeded() {
        if (currentRoute != Routes.INBOX) {
            if (!isWideScreen) {
                navigateToTopLevelTab(Routes.INBOX)
            } else {
                navController.popBackStack(Routes.INBOX, inclusive = false)
            }
        }
    }

    fun closeDrawerIfPhone() {
        if (!isWideScreen) {
            scope.launch { drawerState.close() }
        }
    }

    fun navigateFromDrawer(route: String) {
        closeDrawerIfPhone()
        if (!isWideScreen && route in TopLevelTabRoutes) {
            navigateToTopLevelTab(route)
        } else {
            navController.navigate(route) {
                launchSingleTop = true
            }
        }
    }

    val showMobileBottomBar = !isWideScreen && currentRoute in TopLevelTabRoutes
    val inboxUnreadCount = globalCounts?.inboxUnread?.toInt() ?: 0
    val floatingNavItems = remember(inboxUnreadCount) {
        MobileBottomTabs.map { tab ->
            LiquidGlassNavItem(
                id = tab.route,
                label = tab.label,
                selectedIcon = tab.selectedIcon,
                unselectedIcon = tab.unselectedIcon,
                badgeCount = if (tab.route == Routes.INBOX) inboxUnreadCount else 0,
            )
        }
    }

    val mainNavContent: @Composable () -> Unit = {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(bottom = if (showMobileBottomBar) 82.dp else 8.dp),
                )
            },
            containerColor = MaterialTheme.colorScheme.background,
        ) { innerPadding ->
            CompositionLocalProvider(
                LocalFloatingNavBarClearance provides if (showMobileBottomBar) 92.dp else 0.dp,
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = Routes.INBOX,
                    ) {
                    composable(Routes.INBOX) {
                        InboxScreen(
                            viewModel = viewModel,
                            showDrawerMenuButton = !isWideScreen,
                            onOpenDrawer = { scope.launch { drawerState.open() } },
                            onOpenMessage = { id -> navController.navigate(Routes.messageDetail(id)) },
                            onOpenScanTransfer = {
                                if (!isWideScreen) navigateToTopLevelTab(Routes.TRANSFER)
                                else navController.navigate(Routes.TRANSFER)
                            },
                            onOpenAddAccount = { navController.navigate(Routes.accountEditNew()) },
                            onOpenEditAccount = { accountId -> navController.navigate(Routes.accountEdit(accountId)) },
                            onCompose = { navController.navigate(Routes.compose(ComposeMode.NEW)) },
                            onReplyMessage = { id -> navController.navigate(Routes.compose(ComposeMode.REPLY, id)) },
                            onReplyAllMessage = { id -> navController.navigate(Routes.compose(ComposeMode.REPLY_ALL, id)) },
                            onForwardMessage = { id -> navController.navigate(Routes.compose(ComposeMode.FORWARD, id)) },
                        )
                    }
                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            viewModel = viewModel,
                            showBackButton = isWideScreen,
                            onBack = { navController.popBackStack() },
                            onOpenAccounts = {
                                if (!isWideScreen) navigateToTopLevelTab(Routes.ACCOUNTS)
                                else navController.navigate(Routes.ACCOUNTS)
                            },
                            onOpenTransfer = {
                                if (!isWideScreen) navigateToTopLevelTab(Routes.TRANSFER)
                                else navController.navigate(Routes.TRANSFER)
                            },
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
                            onReply = { id -> navController.navigate(Routes.compose(ComposeMode.REPLY, id)) },
                            onReplyAll = { id -> navController.navigate(Routes.compose(ComposeMode.REPLY_ALL, id)) },
                            onForward = { id -> navController.navigate(Routes.compose(ComposeMode.FORWARD, id)) },
                        )
                    }
                    composable(
                        route = Routes.COMPOSE,
                        arguments = listOf(
                            navArgument("mode") {
                                type = NavType.StringType
                                defaultValue = ComposeMode.NEW.name
                            },
                            navArgument("sourceMessageId") {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                        ),
                    ) { entry ->
                        val modeName = entry.arguments?.getString("mode")
                        val mode = ComposeMode.entries.find { it.name == modeName } ?: ComposeMode.NEW
                        val sourceId = entry.arguments?.getString("sourceMessageId")
                        ComposeScreen(
                            mode = mode,
                            sourceMessageId = sourceId,
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(Routes.ACCOUNTS) {
                        AccountsScreen(
                            viewModel = viewModel,
                            showBackButton = isWideScreen,
                            onBack = { navController.popBackStack() },
                            onAddAccount = { navController.navigate(Routes.accountEditNew()) },
                            onEditAccount = { id -> navController.navigate(Routes.accountEdit(id)) },
                            onOpenAccountVault = { id -> navController.navigate(Routes.accountVault(id)) },
                            onOpenAllVault = { navController.navigate(Routes.VAULT_ALL) },
                            onOpenScanTransfer = {
                                if (!isWideScreen) navigateToTopLevelTab(Routes.TRANSFER)
                                else navController.navigate(Routes.TRANSFER)
                            },
                        )
                    }
                    composable(Routes.FILES) {
                        FilesScreen(
                            viewModel = viewModel,
                            showBackButton = isWideScreen,
                            onBack = { navController.popBackStack() },
                            onOpenMessage = { id -> navController.navigate(Routes.messageDetail(id)) },
                        )
                    }
                    composable(
                        route = Routes.ACCOUNT_VAULT,
                        arguments = listOf(navArgument("accountId") { type = NavType.StringType }),
                    ) { entry ->
                        val accountId = entry.arguments?.getString("accountId")
                        AccountVaultScreen(
                            accountId = accountId,
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                            onAddAccount = { navController.navigate(Routes.accountEditNew()) },
                        )
                    }
                    composable(Routes.VAULT_ALL) {
                        AccountVaultScreen(
                            accountId = null,
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                            onAddAccount = { navController.navigate(Routes.accountEditNew()) },
                        )
                    }
                    composable(
                        route = Routes.ACCOUNT_EDIT_NEW,
                        arguments = listOf(
                            navArgument("preset") {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                        ),
                    ) { entry ->
                        val presetName = entry.arguments?.getString("preset")
                        val initialPreset = presetName?.let { name ->
                            FfiProviderKind.entries.find { it.name == name }
                        }
                        AccountEditScreen(
                            accountId = null,
                            initialPreset = initialPreset,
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
                            initialPreset = null,
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(Routes.TRANSFER) {
                        TransferScreen(
                            viewModel = viewModel,
                            showBackButton = isWideScreen,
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

                    if (showMobileBottomBar) {
                        LiquidGlassFloatingNavBar(
                            items = floatingNavItems,
                            selectedId = currentRoute ?: Routes.INBOX,
                            onSelect = { targetRoute ->
                                if (targetRoute != currentRoute) {
                                    navigateToTopLevelTab(targetRoute)
                                }
                            },
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
    }

    MailDockTheme(
        themeMode = settings?.theme ?: FfiThemeMode.SYSTEM,
        accentColor = settings?.accentColor ?: DEFAULT_ACCENT_COLOR_ID,
    ) {
        if (isWideScreen) {
            val sideWidth by animateDpAsState(
                targetValue = if (mobilePrefs.railCollapsed) 56.dp else 288.dp,
                label = "drawer_rail_width",
            )
            Row(Modifier.fillMaxSize()) {
                if (mobilePrefs.railCollapsed) {
                    MailDockCompactRail(
                        accounts = accounts,
                        currentScope = inboxState.scope,
                        currentViewMode = inboxState.viewMode,
                        scopedCounts = inboxState.scopedCounts,
                        onExpandRail = { viewModel.setRailCollapsed(false) },
                        onSelectViewMode = { mode ->
                            viewModel.setViewMode(mode)
                            navigateToInboxIfNeeded()
                        },
                        onSelectScope = { nextScope ->
                            viewModel.setInboxScope(nextScope)
                            navigateToInboxIfNeeded()
                        },
                        onOpenFiles = { navigateFromDrawer(Routes.FILES) },
                        onOpenTransfer = { navigateFromDrawer(Routes.TRANSFER) },
                        onOpenPush = { navigateFromDrawer(Routes.PUSH) },
                        onOpenAccounts = { navigateFromDrawer(Routes.ACCOUNTS) },
                        onOpenSettings = { navigateFromDrawer(Routes.SETTINGS) },
                        modifier = Modifier.width(sideWidth),
                    )
                } else {
                    MailDockDrawerContent(
                        accounts = accounts,
                        currentScope = inboxState.scope,
                        currentViewMode = inboxState.viewMode,
                        scopedCounts = inboxState.scopedCounts,
                        globalCounts = globalCounts,
                        isSyncing = isSyncing,
                        syncingAccountIds = syncingAccountIds,
                        moreFoldersExpanded = mobilePrefs.moreFoldersExpanded,
                        collapsedProviderGroups = mobilePrefs.collapsedProviderGroups,
                        isWideScreen = true,
                        onCollapseRail = { viewModel.setRailCollapsed(true) },
                        onSyncAll = { viewModel.syncAllInbox() },
                        onSelectViewMode = { mode ->
                            viewModel.setViewMode(mode)
                            navigateToInboxIfNeeded()
                        },
                        onToggleMoreFolders = { viewModel.setMoreFoldersExpanded(!mobilePrefs.moreFoldersExpanded) },
                        onSelectScope = { nextScope ->
                            viewModel.setInboxScope(nextScope)
                            navigateToInboxIfNeeded()
                        },
                        onToggleProviderGroup = { groupId -> viewModel.toggleProviderGroupCollapsed(groupId) },
                        onSyncProviderGroup = { groupId -> viewModel.syncProviderGroup(groupId) },
                        onAddAccountWithPreset = { preset -> navigateFromDrawer(Routes.accountEditNew(preset)) },
                        onEditAccount = { accId -> navigateFromDrawer(Routes.accountEdit(accId)) },
                        onOpenFiles = { navigateFromDrawer(Routes.FILES) },
                        onOpenTransfer = { navigateFromDrawer(Routes.TRANSFER) },
                        onOpenPush = { navigateFromDrawer(Routes.PUSH) },
                        onOpenAccounts = { navigateFromDrawer(Routes.ACCOUNTS) },
                        onOpenSettings = { navigateFromDrawer(Routes.SETTINGS) },
                        modifier = Modifier
                            .width(sideWidth)
                            .fillMaxHeight(),
                    )
                }
                VerticalDivider(color = MailDockThemeTokens.colors.subtleBorder)
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    mainNavContent()
                }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                gesturesEnabled = currentRoute == Routes.INBOX,
                drawerContent = {
                    ModalDrawerSheet(
                        modifier = Modifier.width(304.dp),
                        drawerContainerColor = MailDockThemeTokens.colors.glassElevatedSurface,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                    ) {
                        MailDockDrawerContent(
                            accounts = accounts,
                            currentScope = inboxState.scope,
                            currentViewMode = inboxState.viewMode,
                            scopedCounts = inboxState.scopedCounts,
                            globalCounts = globalCounts,
                            isSyncing = isSyncing,
                            syncingAccountIds = syncingAccountIds,
                            moreFoldersExpanded = mobilePrefs.moreFoldersExpanded,
                            collapsedProviderGroups = mobilePrefs.collapsedProviderGroups,
                            isWideScreen = false,
                            onCollapseRail = {},
                            onSyncAll = { viewModel.syncAllInbox() },
                            onSelectViewMode = { mode ->
                                viewModel.setViewMode(mode)
                                navigateToInboxIfNeeded()
                                closeDrawerIfPhone()
                            },
                            onToggleMoreFolders = { viewModel.setMoreFoldersExpanded(!mobilePrefs.moreFoldersExpanded) },
                            onSelectScope = { nextScope ->
                                viewModel.setInboxScope(nextScope)
                                navigateToInboxIfNeeded()
                                closeDrawerIfPhone()
                            },
                            onToggleProviderGroup = { groupId -> viewModel.toggleProviderGroupCollapsed(groupId) },
                            onSyncProviderGroup = { groupId -> viewModel.syncProviderGroup(groupId) },
                            onAddAccountWithPreset = { preset -> navigateFromDrawer(Routes.accountEditNew(preset)) },
                            onEditAccount = { accId -> navigateFromDrawer(Routes.accountEdit(accId)) },
                            onOpenFiles = { navigateFromDrawer(Routes.FILES) },
                            onOpenTransfer = { navigateFromDrawer(Routes.TRANSFER) },
                            onOpenPush = { navigateFromDrawer(Routes.PUSH) },
                            onOpenAccounts = { navigateFromDrawer(Routes.ACCOUNTS) },
                            onOpenSettings = { navigateFromDrawer(Routes.SETTINGS) },
                        )
                    }
                },
            ) {
                mainNavContent()
            }
        }
    }
}
