package com.familyallowance.app.ui.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.familyallowance.app.R
import com.familyallowance.app.data.sheet.SheetMapper
import com.familyallowance.app.domain.math.MoneyFormatter
import com.familyallowance.app.domain.math.MonthlySummaryCalculator
import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.SpendCategory
import com.familyallowance.app.domain.model.TransactionType
import com.familyallowance.app.domain.usecase.FormValidator
import com.familyallowance.app.ui.theme.WarningAmber
import java.math.BigDecimal

@Composable
fun AddDepositDialog(
    child: ChildMember,
    onDismiss: () -> Unit,
    onSave: (amount: BigDecimal, description: String) -> Unit,
) {
    var amountText by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    val parsedAmount = FormValidator.parsePositiveAmount(amountText)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_deposit_title, child.name)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text(stringResource(R.string.amount_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = amountText.isNotBlank() && parsedAmount == null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.description_label)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { parsedAmount?.let { onSave(it, description) } },
                enabled = parsedAmount != null,
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddSpendDialog(
    child: ChildMember,
    currentBalance: BigDecimal,
    currencySymbol: String,
    categories: List<SpendCategory>,
    onDismiss: () -> Unit,
    onSave: (amount: BigDecimal, categoryCode: String, description: String) -> Unit,
) {
    val isHebrew = LocalConfiguration.current.locales[0]?.language?.let { it == "iw" || it == "he" } == true
    val activeCategories = remember(categories) { categories.filter { it.isActive } }

    var amountText by remember { mutableStateOf("") }
    var selectedCategory by remember {
        mutableStateOf(activeCategories.firstOrNull()?.code ?: MonthlySummaryCalculator.CUSTOM_CATEGORY_CODE)
    }
    var description by remember { mutableStateOf("") }

    val parsedAmount = FormValidator.parsePositiveAmount(amountText)
    val projectedBalance = parsedAmount?.let { currentBalance.subtract(it) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_spend_title, child.name)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text(stringResource(R.string.amount_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = amountText.isNotBlank() && parsedAmount == null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.category_label), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    activeCategories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat.code,
                            onClick = { selectedCategory = cat.code },
                            label = { Text(cat.localizedLabel(isHebrew)) },
                        )
                    }
                    FilterChip(
                        selected = selectedCategory == MonthlySummaryCalculator.CUSTOM_CATEGORY_CODE,
                        onClick = { selectedCategory = MonthlySummaryCalculator.CUSTOM_CATEGORY_CODE },
                        label = { Text(stringResource(R.string.category_custom)) },
                    )
                }
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = {
                        Text(
                            if (selectedCategory == MonthlySummaryCalculator.CUSTOM_CATEGORY_CODE) {
                                stringResource(R.string.custom_reason_label)
                            } else {
                                stringResource(R.string.note_optional_label)
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (projectedBalance != null && projectedBalance < BigDecimal.ZERO) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = WarningAmber.copy(alpha = 0.14f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.negative_balance_warning,
                                child.name,
                                MoneyFormatter.format(projectedBalance, currencySymbol),
                            ),
                            color = WarningAmber,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { parsedAmount?.let { onSave(it, selectedCategory, description) } },
                enabled = parsedAmount != null,
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditTransactionDialog(
    transaction: AllowanceTransaction,
    categories: List<SpendCategory>,
    onDismiss: () -> Unit,
    onSave: (newAmount: BigDecimal, newCategoryCode: String, newDescription: String, newTimestampIso: String) -> Unit,
    onSoftDelete: () -> Unit,
) {
    val isHebrew = LocalConfiguration.current.locales[0]?.language?.let { it == "iw" || it == "he" } == true
    val activeCategories = remember(categories) { categories.filter { it.isActive } }

    var amountText by remember { mutableStateOf(MoneyFormatter.formatPlainNumber(transaction.amount)) }
    var categoryCode by remember { mutableStateOf(transaction.categoryCode.ifBlank { MonthlySummaryCalculator.CUSTOM_CATEGORY_CODE }) }
    var description by remember { mutableStateOf(transaction.description) }
    var timestampIso by remember { mutableStateOf(transaction.timestampIso) }
    var confirmDelete by remember { mutableStateOf(false) }

    val parsedAmount = FormValidator.parsePositiveAmount(amountText)
    val timestampValid = if (timestampIso.isBlank()) {
        SheetMapper.isValidIsoTimestamp(transaction.timestampIso)
    } else {
        SheetMapper.isValidIsoTimestamp(timestampIso)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_tx_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text(stringResource(R.string.amount_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = parsedAmount == null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (transaction.type == TransactionType.SPEND) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        activeCategories.forEach { cat ->
                            FilterChip(
                                selected = categoryCode == cat.code,
                                onClick = { categoryCode = cat.code },
                                label = { Text(cat.localizedLabel(isHebrew)) },
                            )
                        }
                        FilterChip(
                            selected = categoryCode == MonthlySummaryCalculator.CUSTOM_CATEGORY_CODE,
                            onClick = { categoryCode = MonthlySummaryCalculator.CUSTOM_CATEGORY_CODE },
                            label = { Text(stringResource(R.string.category_custom)) },
                        )
                    }
                }
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.description_label)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = timestampIso,
                    onValueChange = { timestampIso = it },
                    label = { Text("ISO Timestamp") },
                    isError = !timestampValid,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (confirmDelete) {
                    Text(
                        text = stringResource(R.string.confirm_delete_tx),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onSoftDelete) {
                            Text(stringResource(R.string.delete_tx), color = MaterialTheme.colorScheme.error)
                        }
                        TextButton(onClick = { confirmDelete = false }) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                } else {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text(stringResource(R.string.delete_tx), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { parsedAmount?.let { onSave(it, categoryCode, description, timestampIso) } },
                enabled = parsedAmount != null && timestampValid,
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
