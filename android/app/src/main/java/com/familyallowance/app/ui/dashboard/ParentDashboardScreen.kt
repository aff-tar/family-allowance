package com.familyallowance.app.ui.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.unit.dp
import com.familyallowance.app.R
import com.familyallowance.app.domain.math.MoneyFormatter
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
    val visibleChildren = snapshot.children.filter {
        showArchived || it.status == ChildStatus.ACTIVE
    }
    val totalBalance = snapshot.children
        .filter { it.status == ChildStatus.ACTIVE }
        .fold(BigDecimal.ZERO) { acc, child ->
            acc.add(snapshot.balancesByChildId[child.childId] ?: BigDecimal.ZERO)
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
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = stringResource(R.string.total_family_balance),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            BalanceText(
                                amount = totalBalance,
                                currencySymbol = currency,
                                style = MaterialTheme.typography.headlineMedium,
                            )
                        }
                    }
                }

                items(visibleChildren, key = { it.childId }) { child ->
                    val balance = snapshot.balancesByChildId[child.childId] ?: BigDecimal.ZERO
                    val avatar = snapshot.avatarsByChildId[child.childId]
                    val isArchived = child.status == ChildStatus.ARCHIVED

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenChild(child) },
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                ChildAvatar(name = child.name, avatar = avatar, size = 52.dp)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = child.name,
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                        if (isArchived) {
                                            AssistChip(
                                                onClick = {},
                                                label = { Text(stringResource(R.string.archived_badge)) },
                                            )
                                        }
                                    }
                                    val weeklyLabel = if (child.weeklyEnabled) {
                                        stringResource(
                                            R.string.weekly_badge,
                                            MoneyFormatter.format(child.weeklyAmount, currency),
                                            dayShortLabel(child.weeklyDay),
                                        )
                                    } else {
                                        stringResource(R.string.weekly_off)
                                    }
                                    Text(
                                        text = weeklyLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                BalanceText(amount = balance, currencySymbol = currency)
                            }

                            if (!isArchived) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Button(
                                        onClick = { onQuickDeposit(child) },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(stringResource(R.string.deposit_action))
                                    }
                                    FilledTonalButton(
                                        onClick = { onQuickSpend(child) },
                                        modifier = Modifier.weight(1f),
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

                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                    ) {
                        Text(stringResource(R.string.show_archived))
                        Switch(checked = showArchived, onCheckedChange = onToggleShowArchived)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}
