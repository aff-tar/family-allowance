package com.familyallowance.app.ui.child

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.familyallowance.app.R
import com.familyallowance.app.domain.math.MoneyFormatter
import com.familyallowance.app.domain.math.MonthlySummaryCalculator
import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.FamilySnapshot
import com.familyallowance.app.domain.model.TransactionType
import com.familyallowance.app.ui.components.BalanceText
import com.familyallowance.app.ui.components.ChildAvatar
import com.familyallowance.app.ui.components.dayShortLabel
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

enum class TxTypeFilter { ALL, DEPOSITS, SPENDS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChildDetailScreen(
    snapshot: FamilySnapshot,
    child: ChildMember,
    isParent: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onBack: (() -> Unit)? = null,
    onQuickDeposit: (() -> Unit)? = null,
    onQuickSpend: (() -> Unit)? = null,
    onEditTransaction: ((AllowanceTransaction) -> Unit)? = null,
    onToggleLanguage: (() -> Unit)? = null,
    onSignOut: (() -> Unit)? = null,
) {
    val currency = snapshot.settings.currencySymbol
    val balance = snapshot.balancesByChildId[child.childId] ?: BigDecimal.ZERO
    val avatar = snapshot.avatarsByChildId[child.childId]
    val isHebrew = LocalConfiguration.current.locales[0]?.language?.let { it == "iw" || it == "he" } == true

    val activeTxs = remember(snapshot.transactions, child.childId, snapshot.settings.timezone) {
        val zoneId = runCatching { ZoneId.of(snapshot.settings.timezone) }.getOrElse { ZoneId.of("Asia/Jerusalem") }
        snapshot.transactions
            .filter { !it.isDeleted && it.childId == child.childId }
            .sortedWith(
                compareByDescending<AllowanceTransaction> { tx ->
                    val trimmed = tx.timestampIso.trim()
                    runCatching { OffsetDateTime.parse(trimmed).toInstant() }
                        .recoverCatching { ZonedDateTime.parse(trimmed).toInstant() }
                        .recoverCatching { Instant.parse(trimmed) }
                        .recoverCatching { LocalDate.parse(trimmed).atStartOfDay(zoneId).toInstant() }
                        .getOrNull() ?: Instant.EPOCH
                }.thenByDescending { it.timestampIso }
            )
    }
    val months = remember(activeTxs) {
        activeTxs.map { it.monthKey }.filter { it.isNotBlank() }.distinct().sortedDescending()
    }
    val monthlySummaries = remember(activeTxs, snapshot.categories, snapshot.settings.timezone) {
        MonthlySummaryCalculator.computeForChild(
            childId = child.childId,
            transactions = activeTxs,
            categories = snapshot.categories,
            timezone = snapshot.settings.timezone,
        )
    }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var typeFilter by rememberSaveable { mutableStateOf(TxTypeFilter.ALL) }
    var monthFilter by rememberSaveable { mutableStateOf<String?>(null) }

    val filteredTxs = remember(activeTxs, typeFilter, monthFilter) {
        activeTxs.filter { tx ->
            val typeOk = when (typeFilter) {
                TxTypeFilter.ALL -> true
                TxTypeFilter.DEPOSITS -> tx.type != TransactionType.SPEND
                TxTypeFilter.SPENDS -> tx.type == TransactionType.SPEND
            }
            val monthOk = monthFilter == null || tx.monthKey == monthFilter
            typeOk && monthOk
        }
    }

    val categoryMap = remember(snapshot.categories) {
        snapshot.categories.associateBy { it.code.lowercase() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(child.name) },
                navigationIcon = {
                    if (isParent && onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.refresh))
                    }
                    if (!isParent && onToggleLanguage != null) {
                        IconButton(onClick = onToggleLanguage) {
                            Icon(Icons.Default.Language, contentDescription = stringResource(R.string.section_language))
                        }
                    }
                    if (!isParent && onSignOut != null) {
                        IconButton(onClick = onSignOut) {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = stringResource(R.string.sign_out))
                        }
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
            Column(modifier = Modifier.fillMaxSize()) {
                // Header Card
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ChildAvatar(name = child.name, avatar = avatar, size = 76.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(child.name, style = MaterialTheme.typography.titleLarge)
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
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            BalanceText(
                                amount = balance,
                                currencySymbol = currency,
                                style = MaterialTheme.typography.headlineSmall,
                            )
                        }
                        if (isParent && child.status == ChildStatus.ACTIVE &&
                            onQuickDeposit != null && onQuickSpend != null
                        ) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onQuickDeposit, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.Add, contentDescription = null)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.deposit_action))
                                }
                                FilledTonalButton(onClick = onQuickSpend, modifier = Modifier.weight(1f)) {
                                    Icon(Icons.Default.Remove, contentDescription = null)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.spend_action))
                                }
                            }
                        }
                    }
                }

                TabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text(stringResource(R.string.tab_transactions)) },
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text(stringResource(R.string.tab_monthly_summary)) },
                    )
                }

                if (selectedTab == 0) {
                    // Filters
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        item {
                            FilterChip(
                                selected = typeFilter == TxTypeFilter.ALL,
                                onClick = { typeFilter = TxTypeFilter.ALL },
                                label = { Text(stringResource(R.string.filter_all_types)) },
                            )
                        }
                        item {
                            FilterChip(
                                selected = typeFilter == TxTypeFilter.DEPOSITS,
                                onClick = { typeFilter = TxTypeFilter.DEPOSITS },
                                label = { Text(stringResource(R.string.filter_deposits)) },
                            )
                        }
                        item {
                            FilterChip(
                                selected = typeFilter == TxTypeFilter.SPENDS,
                                onClick = { typeFilter = TxTypeFilter.SPENDS },
                                label = { Text(stringResource(R.string.filter_spends)) },
                            )
                        }
                        item {
                            FilterChip(
                                selected = monthFilter == null,
                                onClick = { monthFilter = null },
                                label = { Text(stringResource(R.string.filter_all_months)) },
                            )
                        }
                        items(months) { m ->
                            FilterChip(
                                selected = monthFilter == m,
                                onClick = { monthFilter = if (monthFilter == m) null else m },
                                label = { Text(m) },
                            )
                        }
                    }

                    if (filteredTxs.isEmpty()) {
                        Text(
                            text = stringResource(R.string.no_transactions),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(filteredTxs, key = { "${it.txId}_${it.sheetRowIndex}" }) { tx ->
                                val typeLabel = when (tx.type) {
                                    TransactionType.INITIAL -> stringResource(R.string.tx_type_initial)
                                    TransactionType.AUTO_WEEKLY -> stringResource(R.string.tx_type_auto_weekly)
                                    TransactionType.DEPOSIT -> stringResource(R.string.tx_type_deposit)
                                    TransactionType.SPEND -> {
                                        val cat = categoryMap[tx.categoryCode.lowercase()]
                                        when {
                                            cat != null -> cat.localizedLabel(isHebrew)
                                            tx.categoryCode == MonthlySummaryCalculator.CUSTOM_CATEGORY_CODE ->
                                                stringResource(R.string.category_custom)
                                            tx.categoryCode.isNotBlank() -> tx.categoryCode
                                            else -> stringResource(R.string.tx_type_spend)
                                        }
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .let { mod ->
                                            if (isParent && onEditTransaction != null) {
                                                mod.clickable { onEditTransaction(tx) }
                                            } else {
                                                mod
                                            }
                                        }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(typeLabel, style = MaterialTheme.typography.titleSmall)
                                        if (tx.description.isNotBlank()) {
                                            Text(
                                                text = tx.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Text(
                                            text = tx.timestampIso.take(10),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    BalanceText(
                                        amount = tx.signedAmount,
                                        currencySymbol = currency,
                                        style = MaterialTheme.typography.titleMedium,
                                        showPlusForPositive = true,
                                    )
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(monthlySummaries, key = { it.monthKey }) { summary ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(summary.monthKey, style = MaterialTheme.typography.titleMedium)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(stringResource(R.string.monthly_deposits))
                                        BalanceText(
                                            amount = summary.totalDeposits,
                                            currencySymbol = currency,
                                            style = MaterialTheme.typography.bodyLarge,
                                            showPlusForPositive = true,
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(stringResource(R.string.monthly_spend))
                                        BalanceText(
                                            amount = summary.totalSpend.negate(),
                                            currencySymbol = currency,
                                            style = MaterialTheme.typography.bodyLarge,
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(stringResource(R.string.monthly_net))
                                        BalanceText(
                                            amount = summary.netChange,
                                            currencySymbol = currency,
                                            style = MaterialTheme.typography.bodyLarge,
                                            showPlusForPositive = true,
                                        )
                                    }
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    if (summary.spendByCategory.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.no_spend_this_month),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    } else {
                                        summary.spendByCategory.forEach { catTotal ->
                                            val label = buildString {
                                                append(catTotal.localizedLabel(isHebrew))
                                                if (catTotal.isDeactivated) {
                                                    append(" ")
                                                    append(stringResource(R.string.category_deactivated_suffix))
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(label, style = MaterialTheme.typography.bodyMedium)
                                                Text(
                                                    text = MoneyFormatter.format(catTotal.totalSpend, currency),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
