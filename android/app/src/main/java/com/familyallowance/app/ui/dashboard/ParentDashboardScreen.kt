package com.familyallowance.app.ui.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.familyallowance.app.R
import com.familyallowance.app.domain.math.MoneyFormatter
import com.familyallowance.app.domain.model.AvatarRecord
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.FamilySnapshot
import com.familyallowance.app.ui.components.BalanceText
import com.familyallowance.app.ui.components.ChildAvatar
import com.familyallowance.app.ui.components.dayShortLabel
import com.familyallowance.app.ui.components.openSpreadsheetInBrowser
import java.math.BigDecimal

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParentDashboardScreen(
    snapshot: FamilySnapshot,
    showArchived: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onToggleShowArchived: (Boolean) -> Unit,
    onOpenChild: (ChildMember) -> Unit,
    onQuickDeposit: (ChildMember) -> Unit,
    onQuickSpend: (ChildMember) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val currency = snapshot.settings.currencySymbol
    val hasArchived = snapshot.children.any { it.status == ChildStatus.ARCHIVED }
    val showArchivedToggle = hasArchived || showArchived
    val visibleChildren = snapshot.children.filter {
        showArchived || it.status == ChildStatus.ACTIVE
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.dashboard_title)) },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.refresh))
                    }
                    IconButton(onClick = { openSpreadsheetInBrowser(context, snapshot.spreadsheetId) }) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.open_sheet))
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings))
                    }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val footerReserve = if (showArchivedToggle) 52.dp else 0.dp
                val verticalPadding = 24.dp
                val gap = 12.dp
                val totalGaps = gap * (visibleChildren.size - 1).coerceAtLeast(0)
                val perCardHeight = (maxHeight - footerReserve - verticalPadding - totalGaps) /
                    visibleChildren.size.coerceAtLeast(1)
                val fitToScreen = visibleChildren.isNotEmpty() && perCardHeight >= 196.dp

                if (fitToScreen) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        visibleChildren.forEach { child ->
                            ChildDashboardCard(
                                child = child,
                                balance = snapshot.balancesByChildId[child.childId] ?: BigDecimal.ZERO,
                                avatar = snapshot.avatarsByChildId[child.childId],
                                currency = currency,
                                minCardHeight = perCardHeight,
                                modifier = Modifier.fillMaxWidth(),
                                onOpenChild = { onOpenChild(child) },
                                onQuickDeposit = { onQuickDeposit(child) },
                                onQuickSpend = { onQuickSpend(child) },
                            )
                        }
                        if (showArchivedToggle) {
                            ShowArchivedRow(
                                showArchived = showArchived,
                                onToggleShowArchived = onToggleShowArchived,
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        item { Spacer(modifier = Modifier.height(4.dp)) }
                        items(visibleChildren, key = { "${it.childId}_${it.sheetRowIndex}" }) { child ->
                            ChildDashboardCard(
                                child = child,
                                balance = snapshot.balancesByChildId[child.childId] ?: BigDecimal.ZERO,
                                avatar = snapshot.avatarsByChildId[child.childId],
                                currency = currency,
                                minCardHeight = null,
                                modifier = Modifier.fillMaxWidth(),
                                onOpenChild = { onOpenChild(child) },
                                onQuickDeposit = { onQuickDeposit(child) },
                                onQuickSpend = { onQuickSpend(child) },
                            )
                        }
                        if (showArchivedToggle) {
                            item {
                                ShowArchivedRow(
                                    showArchived = showArchived,
                                    onToggleShowArchived = onToggleShowArchived,
                                )
                            }
                        }
                        item { Spacer(modifier = Modifier.height(12.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChildDashboardCard(
    child: ChildMember,
    balance: BigDecimal,
    avatar: AvatarRecord?,
    currency: String,
    minCardHeight: Dp?,
    modifier: Modifier = Modifier,
    onOpenChild: () -> Unit,
    onQuickDeposit: () -> Unit,
    onQuickSpend: () -> Unit,
) {
    val isArchived = child.status == ChildStatus.ARCHIVED
    val useVerticalHero = minCardHeight != null && minCardHeight >= 312.dp
    val weeklyLabel = if (child.weeklyEnabled) {
        stringResource(
            R.string.weekly_badge,
            MoneyFormatter.format(child.weeklyAmount, currency),
            dayShortLabel(child.weeklyDay),
        )
    } else {
        stringResource(R.string.weekly_off)
    }

    Card(
        modifier = modifier.clickable(onClick = onOpenChild),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .let { if (minCardHeight != null) it.heightIn(min = minCardHeight) else it }
                .padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalAlignment = if (useVerticalHero) Alignment.CenterHorizontally else Alignment.Start,
            verticalArrangement = when {
                isArchived && minCardHeight != null -> Arrangement.Center
                minCardHeight != null -> Arrangement.SpaceBetween
                else -> Arrangement.spacedBy(14.dp)
            },
        ) {
            if (useVerticalHero) {
                val avatarSize = (minCardHeight!! - 216.dp).coerceIn(96.dp, 148.dp)
                ChildAvatar(name = child.name, avatar = avatar, size = avatarSize)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = child.name,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isArchived) {
                            AssistChip(
                                onClick = {},
                                label = { Text(stringResource(R.string.archived_badge)) },
                            )
                        }
                    }
                    BalanceText(
                        amount = balance,
                        currencySymbol = currency,
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = weeklyLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                val avatarSize = if (minCardHeight != null) {
                    (minCardHeight * 0.36f).coerceIn(80.dp, 108.dp)
                } else {
                    84.dp
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .let {
                            if (!isArchived && minCardHeight != null) it.padding(bottom = 14.dp) else it
                        },
                ) {
                    ChildAvatar(name = child.name, avatar = avatar, size = avatarSize)
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = child.name,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (isArchived) {
                                AssistChip(
                                    onClick = {},
                                    label = { Text(stringResource(R.string.archived_badge)) },
                                )
                            }
                        }
                        BalanceText(
                            amount = balance,
                            currencySymbol = currency,
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text(
                            text = weeklyLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (!isArchived) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Button(
                        onClick = onQuickDeposit,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.deposit_action))
                    }
                    FilledTonalButton(
                        onClick = onQuickSpend,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.spend_action))
                    }
                }
            }
        }
    }
}

@Composable
private fun ShowArchivedRow(
    showArchived: Boolean,
    onToggleShowArchived: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp),
    ) {
        Text(stringResource(R.string.show_archived))
        Switch(checked = showArchived, onCheckedChange = onToggleShowArchived)
    }
}
