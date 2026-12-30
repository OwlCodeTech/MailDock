package com.maildock.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuOpen
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AllInbox
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Drafts
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ReportGmailerrorred
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maildock.android.ui.model.InboxScope
import com.maildock.android.ui.model.MailboxViewMode
import com.maildock.android.ui.model.ProviderGroupId
import com.maildock.android.ui.model.ProviderGroupSection
import com.maildock.android.ui.model.groupAccountsByProvider
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.folderLabel
import com.maildock.android.ui.util.parseComposeColor
import uniffi.maildock_uniffi.FfiAccountSummary
import uniffi.maildock_uniffi.FfiFolderCounts
import uniffi.maildock_uniffi.FfiFolderKind
import uniffi.maildock_uniffi.FfiProviderKind

@Composable
fun MailDockDrawerContent(
    accounts: List<FfiAccountSummary>,
    currentScope: InboxScope,
    currentViewMode: MailboxViewMode,
    scopedCounts: FfiFolderCounts?,
    globalCounts: FfiFolderCounts?,
    isSyncing: Boolean,
    syncingAccountIds: Set<String>,
    moreFoldersExpanded: Boolean,
    collapsedProviderGroups: Set<String>,
    isWideScreen: Boolean,
    onCollapseRail: () -> Unit,
    onSyncAll: () -> Unit,
    onSelectViewMode: (MailboxViewMode) -> Unit,
    onToggleMoreFolders: () -> Unit,
    onSelectScope: (InboxScope) -> Unit,
    onToggleProviderGroup: (ProviderGroupId) -> Unit,
    onSyncProviderGroup: (ProviderGroupId) -> Unit,
    onAddAccountWithPreset: (FfiProviderKind?) -> Unit,
    onEditAccount: (String) -> Unit,
    onOpenFiles: () -> Unit,
    onOpenTransfer: () -> Unit,
    onOpenPush: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MailDockThemeTokens.colors
    val providerSections = remember(accounts) { groupAccountsByProvider(accounts) }
    val allUnreadTotal = remember(accounts, globalCounts) {
        globalCounts?.inboxUnread?.toInt() ?: accounts.sumOf { it.unreadCount.toInt() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.glassElevatedSurface)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // 1. Brand Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "M",
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = "MailDock",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onSyncAll,
                enabled = !isSyncing && accounts.isNotEmpty(),
                modifier = Modifier.size(36.dp),
            ) {
                if (isSyncing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "刷新全部邮箱",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (isWideScreen) {
                IconButton(
                    onClick = onCollapseRail,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.MenuOpen,
                        contentDescription = "收起侧栏",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        HorizontalDivider(color = tokens.subtleBorder)

        // Scrollable body: Quick Views + More Folders + 3-Tier Account Tree
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Section A: Top 3 Quick Views
            DrawerSectionLabel("快捷视图")

            QuickViewPillRow(
                label = "收件箱",
                icon = if (currentViewMode == MailboxViewMode.Inbox) Icons.Filled.Inbox else Icons.Outlined.Inbox,
                count = scopedCounts?.inboxUnread?.toInt() ?: 0,
                selected = currentViewMode == MailboxViewMode.Inbox,
                onClick = { onSelectViewMode(MailboxViewMode.Inbox) },
            )
            QuickViewPillRow(
                label = "所有未读",
                icon = if (currentViewMode == MailboxViewMode.AllUnread) Icons.Filled.MarkEmailUnread else Icons.Outlined.MarkEmailUnread,
                count = scopedCounts?.allUnread?.toInt() ?: 0,
                selected = currentViewMode == MailboxViewMode.AllUnread,
                onClick = { onSelectViewMode(MailboxViewMode.AllUnread) },
            )
            QuickViewPillRow(
                label = "已加星标",
                icon = if (currentViewMode == MailboxViewMode.Starred) Icons.Filled.Star else Icons.Outlined.StarOutline,
                iconTint = if (currentViewMode == MailboxViewMode.Starred) tokens.starAccent else null,
                count = scopedCounts?.starred?.toInt() ?: 0,
                selected = currentViewMode == MailboxViewMode.Starred,
                onClick = { onSelectViewMode(MailboxViewMode.Starred) },
            )

            // Section B: Collapsible More Folders (default collapsed)
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onToggleMoreFolders)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (moreFoldersExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (moreFoldersExpanded) "收起" else "更多",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AnimatedVisibility(
                visible = moreFoldersExpanded,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val junkUnread = scopedCounts?.junkUnread?.toInt() ?: 0
                    val junkTotal = scopedCounts?.junk?.toInt() ?: 0
                    MoreFolderPillRow(
                        folder = FfiFolderKind.JUNK,
                        icon = Icons.Outlined.ReportGmailerrorred,
                        count = if (junkUnread > 0) junkUnread else junkTotal,
                        highlightAmber = junkUnread > 0,
                        selected = currentViewMode == MailboxViewMode.MoreFolder(FfiFolderKind.JUNK),
                        onClick = { onSelectViewMode(MailboxViewMode.MoreFolder(FfiFolderKind.JUNK)) },
                    )
                    MoreFolderPillRow(
                        folder = FfiFolderKind.SENT,
                        icon = Icons.AutoMirrored.Outlined.Send,
                        count = scopedCounts?.sent?.toInt() ?: 0,
                        highlightAmber = false,
                        selected = currentViewMode == MailboxViewMode.MoreFolder(FfiFolderKind.SENT),
                        onClick = { onSelectViewMode(MailboxViewMode.MoreFolder(FfiFolderKind.SENT)) },
                    )
                    MoreFolderPillRow(
                        folder = FfiFolderKind.DRAFTS,
                        icon = Icons.Outlined.Drafts,
                        count = scopedCounts?.drafts?.toInt() ?: 0,
                        highlightAmber = false,
                        selected = currentViewMode == MailboxViewMode.MoreFolder(FfiFolderKind.DRAFTS),
                        onClick = { onSelectViewMode(MailboxViewMode.MoreFolder(FfiFolderKind.DRAFTS)) },
                    )
                    MoreFolderPillRow(
                        folder = FfiFolderKind.TRASH,
                        icon = Icons.Outlined.DeleteOutline,
                        count = scopedCounts?.trash?.toInt() ?: 0,
                        highlightAmber = false,
                        selected = currentViewMode == MailboxViewMode.MoreFolder(FfiFolderKind.TRASH),
                        onClick = { onSelectViewMode(MailboxViewMode.MoreFolder(FfiFolderKind.TRASH)) },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = tokens.subtleBorder, modifier = Modifier.padding(horizontal = 4.dp))
            Spacer(Modifier.height(8.dp))

            // Section C: 3-Tier Layered Provider Account Tree
            DrawerSectionLabel("邮箱账户")

            // Tier 1: All Accounts (always visible)
            QuickViewPillRow(
                label = "全部邮箱",
                icon = Icons.Outlined.AllInbox,
                count = allUnreadTotal,
                selected = currentScope is InboxScope.All,
                onClick = { onSelectScope(InboxScope.All) },
            )

            // Tier 2 + Tier 3: Provider Groups & Indented Accounts
            if (providerSections.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onAddAccountWithPreset(null) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "添加第一个邮箱",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                Spacer(Modifier.height(2.dp))
                providerSections.forEach { section ->
                    val isCollapsed = section.groupId.name in collapsedProviderGroups
                    ProviderGroupTreeBlock(
                        section = section,
                        currentScope = currentScope,
                        isCollapsed = isCollapsed,
                        isSyncing = isSyncing,
                        syncingAccountIds = syncingAccountIds,
                        onSelectGroupScope = { onSelectScope(InboxScope.ProviderGroup(section.groupId)) },
                        onToggleCollapsed = { onToggleProviderGroup(section.groupId) },
                        onSyncGroup = { onSyncProviderGroup(section.groupId) },
                        onAddWithPreset = { onAddAccountWithPreset(section.groupId.defaultPreset) },
                        onSelectAccount = { accId -> onSelectScope(InboxScope.SingleAccount(accId)) },
                        onEditAccount = onEditAccount,
                    )
                }
            }
        }

        // 5. Drawer Footer
        HorizontalDivider(color = tokens.subtleBorder)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (isWideScreen) {
                DrawerFooterRow(
                    icon = Icons.Outlined.Folder,
                    label = "文件与附件",
                    onClick = onOpenFiles,
                )
                DrawerFooterRow(
                    icon = Icons.Outlined.QrCodeScanner,
                    label = "多端扫码同步",
                    onClick = onOpenTransfer,
                )
                DrawerFooterRow(
                    icon = Icons.Outlined.NotificationsActive,
                    label = "推送与保活",
                    onClick = onOpenPush,
                )
                DrawerFooterRow(
                    icon = Icons.Outlined.AlternateEmail,
                    label = "邮箱管理",
                    onClick = onOpenAccounts,
                )
                DrawerFooterRow(
                    icon = Icons.Outlined.Settings,
                    label = "偏好设置",
                    onClick = onOpenSettings,
                )
            } else {
                DrawerFooterRow(
                    icon = Icons.Outlined.NotificationsActive,
                    label = "推送与保活",
                    onClick = onOpenPush,
                )
            }
        }
    }
}

@Composable
fun MailDockCompactRail(
    accounts: List<FfiAccountSummary>,
    currentScope: InboxScope,
    currentViewMode: MailboxViewMode,
    scopedCounts: FfiFolderCounts?,
    onExpandRail: () -> Unit,
    onSelectViewMode: (MailboxViewMode) -> Unit,
    onSelectScope: (InboxScope) -> Unit,
    onOpenFiles: () -> Unit,
    onOpenTransfer: () -> Unit,
    onOpenPush: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MailDockThemeTokens.colors
    val providerSections = remember(accounts) { groupAccountsByProvider(accounts) }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .background(tokens.glassElevatedSurface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconButton(onClick = onExpandRail, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Outlined.Menu, contentDescription = "展开导航栏", modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = tokens.subtleBorder, modifier = Modifier.padding(horizontal = 10.dp))
        Spacer(Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CompactRailIconButton(
                icon = if (currentViewMode == MailboxViewMode.Inbox) Icons.Filled.Inbox else Icons.Outlined.Inbox,
                contentDescription = "收件箱",
                selected = currentViewMode == MailboxViewMode.Inbox,
                badgeCount = scopedCounts?.inboxUnread?.toInt() ?: 0,
                onClick = { onSelectViewMode(MailboxViewMode.Inbox) },
            )
            CompactRailIconButton(
                icon = if (currentViewMode == MailboxViewMode.AllUnread) Icons.Filled.MarkEmailUnread else Icons.Outlined.MarkEmailUnread,
                contentDescription = "所有未读",
                selected = currentViewMode == MailboxViewMode.AllUnread,
                badgeCount = scopedCounts?.allUnread?.toInt() ?: 0,
                onClick = { onSelectViewMode(MailboxViewMode.AllUnread) },
            )
            CompactRailIconButton(
                icon = if (currentViewMode == MailboxViewMode.Starred) Icons.Filled.Star else Icons.Outlined.StarOutline,
                contentDescription = "已加星标",
                selected = currentViewMode == MailboxViewMode.Starred,
                badgeCount = scopedCounts?.starred?.toInt() ?: 0,
                iconTint = if (currentViewMode == MailboxViewMode.Starred) tokens.starAccent else null,
                onClick = { onSelectViewMode(MailboxViewMode.Starred) },
            )

            HorizontalDivider(color = tokens.subtleBorder, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))

            CompactRailIconButton(
                icon = Icons.Outlined.AllInbox,
                contentDescription = "全部邮箱",
                selected = currentScope is InboxScope.All,
                badgeCount = 0,
                onClick = { onSelectScope(InboxScope.All) },
            )
            providerSections.forEach { section ->
                val selected = currentScope == InboxScope.ProviderGroup(section.groupId)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectScope(InboxScope.ProviderGroup(section.groupId)) },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = section.groupId.glyph.take(3),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = tokens.subtleBorder, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
        CompactRailIconButton(Icons.Outlined.Folder, "文件与附件", false, 0, onClick = onOpenFiles)
        CompactRailIconButton(Icons.Outlined.QrCodeScanner, "多端扫码同步", false, 0, onClick = onOpenTransfer)
        CompactRailIconButton(Icons.Outlined.NotificationsActive, "推送与保活", false, 0, onClick = onOpenPush)
        CompactRailIconButton(Icons.Outlined.AlternateEmail, "邮箱管理", false, 0, onClick = onOpenAccounts)
        CompactRailIconButton(Icons.Outlined.Settings, "偏好设置", false, 0, onClick = onOpenSettings)
    }
}

@Composable
private fun CompactRailIconButton(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    badgeCount: Int,
    iconTint: Color? = null,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            val tint = iconTint ?: if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            if (badgeCount > 0) {
                BadgedBox(
                    badge = {
                        Badge {
                            Text(if (badgeCount > 99) "99+" else "$badgeCount", fontSize = 9.sp)
                        }
                    },
                ) {
                    Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(20.dp))
                }
            } else {
                Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun DrawerSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

@Composable
private fun QuickViewPillRow(
    label: String,
    icon: ImageVector,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    iconTint: Color? = null,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint ?: if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (count > 0) {
            TabularCountBadge(
                count = count,
                containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MoreFolderPillRow(
    folder: FfiFolderKind,
    icon: ImageVector,
    count: Int,
    highlightAmber: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = folderLabel(folder),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = fg,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (count > 0) {
            TabularCountBadge(
                count = count,
                containerColor = if (highlightAmber) tokens.securityContainer else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (highlightAmber) tokens.securityContent else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProviderGroupTreeBlock(
    section: ProviderGroupSection,
    currentScope: InboxScope,
    isCollapsed: Boolean,
    isSyncing: Boolean,
    syncingAccountIds: Set<String>,
    onSelectGroupScope: () -> Unit,
    onToggleCollapsed: () -> Unit,
    onSyncGroup: () -> Unit,
    onAddWithPreset: () -> Unit,
    onSelectAccount: (String) -> Unit,
    onEditAccount: (String) -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val groupSelected = currentScope == InboxScope.ProviderGroup(section.groupId)
    val guideColor = tokens.subtleBorder

    Column(modifier = Modifier.fillMaxWidth()) {
        // Tier 2: Provider Group Header Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (groupSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f) else Color.Transparent)
                .clickable(onClick = onSelectGroupScope)
                .padding(start = 4.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onToggleCollapsed),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isCollapsed) Icons.Outlined.ChevronRight else Icons.Outlined.ExpandMore,
                    contentDescription = if (isCollapsed) "展开分组" else "折叠分组",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
            ProviderMonogramBadge(section.groupId)
            Spacer(Modifier.width(8.dp))
            Text(
                text = section.groupId.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (groupSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (groupSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Text(
                    text = "${section.accounts.size}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            if (section.unreadCount > 0) {
                Spacer(Modifier.width(4.dp))
                TabularCountBadge(
                    count = section.unreadCount,
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    contentColor = MaterialTheme.colorScheme.primary,
                )
            }
            IconButton(
                onClick = onSyncGroup,
                enabled = !isSyncing,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "同步 ${section.groupId.label}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
            }
            IconButton(
                onClick = onAddWithPreset,
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = "添加 ${section.groupId.label} 账号",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        // Tier 3: Indented Account Rows with 1.dp vertical guide line
        AnimatedVisibility(
            visible = !isCollapsed,
            enter = expandVertically(),
            exit = shrinkVertically(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 17.dp)
                    .drawBehind {
                        drawLine(
                            color = guideColor,
                            start = Offset(0f, 0f),
                            end = Offset(0f, size.height),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                    .padding(start = 10.dp, top = 2.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                section.accounts.forEach { account ->
                    val accountSelected = currentScope == InboxScope.SingleAccount(account.id)
                    val accountSyncing = account.id in syncingAccountIds
                    AccountTreeRow(
                        account = account,
                        groupId = section.groupId,
                        selected = accountSelected,
                        isSyncing = accountSyncing,
                        onClick = { onSelectAccount(account.id) },
                        onEdit = { onEditAccount(account.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountTreeRow(
    account: FfiAccountSummary,
    groupId: ProviderGroupId,
    selected: Boolean,
    isSyncing: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
) {
    val dotColor = parseComposeColor(account.color, MaterialTheme.colorScheme.primary)
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f) else Color.Transparent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = account.label.ifBlank { account.email },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (groupId == ProviderGroupId.NETEASE) {
                    val domainTag = when (account.provider) {
                        FfiProviderKind.NETEASE163 -> "163"
                        FfiProviderKind.NETEASE126 -> "126"
                        else -> null
                    }
                    if (domainTag != null) {
                        MiniTreeTag(domainTag)
                    }
                }
                if (account.useProxy) {
                    MiniTreeTag("代理")
                }
            }
            Text(
                text = account.email,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(4.dp))
        if (isSyncing) {
            CircularProgressIndicator(
                modifier = Modifier.size(13.dp),
                strokeWidth = 1.8.dp,
            )
            Spacer(Modifier.width(4.dp))
        } else if (!account.lastError.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.error),
            )
            Spacer(Modifier.width(4.dp))
        }
        val unread = account.unreadCount.toInt()
        if (unread > 0) {
            TabularCountBadge(
                count = unread,
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(
            onClick = onEdit,
            modifier = Modifier.size(28.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = "编辑 ${account.label}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun ProviderMonogramBadge(groupId: ProviderGroupId) {
    val (bg, fg) = when (groupId) {
        ProviderGroupId.GMAIL -> Color(0xFFFEE2E2) to Color(0xFFDC2626)
        ProviderGroupId.QQ -> Color(0xFFDBEAFE) to Color(0xFF1D4ED8)
        ProviderGroupId.NETEASE -> Color(0xFFFFE4E6) to Color(0xFFBE123C)
        ProviderGroupId.OUTLOOK -> Color(0xFFE0F2FE) to Color(0xFF0369A1)
        ProviderGroupId.CUSTOM -> Color(0xFFEDE9FE) to Color(0xFF6D28D9)
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
        modifier = Modifier.size(22.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = groupId.glyph.take(3),
                color = fg,
                fontWeight = FontWeight.Bold,
                fontSize = if (groupId.glyph.length > 2) 7.5.sp else 10.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MiniTreeTag(text: String) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun TabularCountBadge(
    count: Int,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
    ) {
        Text(
            text = if (count > 999) "999+" else "$count",
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = contentColor,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun DrawerFooterRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
