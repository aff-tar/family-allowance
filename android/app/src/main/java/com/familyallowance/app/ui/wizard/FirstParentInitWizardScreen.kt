package com.familyallowance.app.ui.wizard

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.familyallowance.app.BuildConfig
import com.familyallowance.app.R
import com.familyallowance.app.data.sheet.WizardChildDraft
import com.familyallowance.app.data.sheet.WizardInitInput
import com.familyallowance.app.data.sheet.WizardParentDraft
import com.familyallowance.app.domain.math.WeekDays
import com.familyallowance.app.domain.usecase.AvatarCompressor
import com.familyallowance.app.domain.usecase.FormValidator
import com.familyallowance.app.ui.components.dayShortLabel
import com.familyallowance.app.ui.components.openSpreadsheetInBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.ZoneId

private data class ParentDraftUi(
    val name: String,
    val email: String,
    val isPrimary: Boolean,
)

private data class ChildDraftUi(
    val name: String,
    val email: String,
    val initialBalance: String,
    val weeklyAmount: String,
    val weeklyDay: Int,
    val weeklyEnabled: Boolean,
    val avatarBase64: String? = null,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FirstParentInitWizardScreen(
    spreadsheetId: String,
    signedInEmail: String,
    signedInName: String,
    isInitializing: Boolean = false,
    onInitialize: (WizardInitInput) -> Unit,
    onChangeSheet: () -> Unit = {},
    onSignOut: () -> Unit = {},
    onMessage: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableIntStateOf(1) }

    var currencyCode by rememberSaveable { mutableStateOf(BuildConfig.DEFAULT_CURRENCY_CODE) }
    var currencySymbol by rememberSaveable { mutableStateOf(BuildConfig.DEFAULT_CURRENCY_SYMBOL) }
    var timezone by rememberSaveable { mutableStateOf(BuildConfig.DEFAULT_TIMEZONE) }
    var triggerHour by rememberSaveable { mutableStateOf(BuildConfig.DEFAULT_WEEKLY_TRIGGER_HOUR.toString()) }

    val defaultParentNames = remember {
        BuildConfig.DEFAULT_PARENTS.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }
    val parentDrafts = rememberSaveable(
        saver = listSaver(
            save = { list ->
                list.flatMap { listOf(it.name, it.email, it.isPrimary.toString()) }
            },
            restore = { flat ->
                flat.chunked(3).map { chunk ->
                    ParentDraftUi(
                        name = chunk.getOrElse(0) { "" },
                        email = chunk.getOrElse(1) { "" },
                        isPrimary = chunk.getOrElse(2) { "false" }.toBoolean(),
                    )
                }.toMutableStateList()
            },
        )
    ) {
        mutableStateListOf<ParentDraftUi>().apply {
            val firstName = defaultParentNames.firstOrNull() ?: signedInName.ifBlank { "Parent 1" }
            add(ParentDraftUi(name = firstName, email = signedInEmail, isPrimary = true))
            defaultParentNames.drop(1).forEach { pName ->
                add(ParentDraftUi(name = pName, email = "", isPrimary = false))
            }
        }
    }

    val defaultChildNames = remember {
        BuildConfig.DEFAULT_CHILDREN.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }
    val childDrafts = rememberSaveable(
        saver = listSaver(
            save = { list ->
                // Intentionally exclude avatarBase64 from Bundle to prevent TransactionTooLargeException
                list.flatMap {
                    listOf(
                        it.name,
                        it.email,
                        it.initialBalance,
                        it.weeklyAmount,
                        it.weeklyDay.toString(),
                        it.weeklyEnabled.toString(),
                    )
                }
            },
            restore = { flat ->
                flat.chunked(6).map { chunk ->
                    ChildDraftUi(
                        name = chunk.getOrElse(0) { "" },
                        email = chunk.getOrElse(1) { "" },
                        initialBalance = chunk.getOrElse(2) { "0" },
                        weeklyAmount = chunk.getOrElse(3) { "50" },
                        weeklyDay = chunk.getOrElse(4) { BuildConfig.DEFAULT_WEEKLY_DAY.toString() }
                            .toIntOrNull() ?: BuildConfig.DEFAULT_WEEKLY_DAY,
                        weeklyEnabled = chunk.getOrElse(5) { "true" }.toBoolean(),
                    )
                }.toMutableStateList()
            },
        )
    ) {
        mutableStateListOf<ChildDraftUi>().apply {
            defaultChildNames.forEach { cName ->
                add(
                    ChildDraftUi(
                        name = cName,
                        email = "",
                        initialBalance = "0",
                        weeklyAmount = "50",
                        weeklyDay = BuildConfig.DEFAULT_WEEKLY_DAY,
                        weeklyEnabled = true,
                    )
                )
            }
        }
    }

    var avatarTargetIndex by rememberSaveable { mutableIntStateOf(-1) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val idx = avatarTargetIndex
        if (uri != null && idx in childDrafts.indices) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        AvatarCompressor.decodeAndCompress(context, uri)
                    }
                }.onSuccess { compressed ->
                    if (idx in childDrafts.indices) {
                        childDrafts[idx] = childDrafts[idx].copy(avatarBase64 = compressed.base64)
                    }
                }.onFailure { err ->
                    onMessage(err.message ?: "Could not process selected photo")
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.wizard_title)) },
                actions = {
                    TextButton(onClick = onChangeSheet) {
                        Text(stringResource(R.string.change_sheet))
                    }
                    IconButton(onClick = onSignOut) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = stringResource(R.string.sign_out))
                    }
                },
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (step) {
                1 -> {
                    Text(stringResource(R.string.wizard_step_1), style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = currencyCode,
                        onValueChange = { currencyCode = it },
                        label = { Text(stringResource(R.string.currency_code_label)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = currencySymbol,
                        onValueChange = { currencySymbol = it },
                        label = { Text(stringResource(R.string.currency_symbol_label)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = timezone,
                        onValueChange = { timezone = it },
                        label = { Text(stringResource(R.string.timezone_label)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = triggerHour,
                        onValueChange = { triggerHour = it },
                        label = { Text(stringResource(R.string.trigger_hour_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                2 -> {
                    Text(stringResource(R.string.wizard_step_2), style = MaterialTheme.typography.titleMedium)
                    parentDrafts.forEachIndexed { idx, p ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = p.name,
                                    onValueChange = { parentDrafts[idx] = p.copy(name = it) },
                                    label = { Text(stringResource(R.string.name_label)) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = p.email,
                                    onValueChange = { parentDrafts[idx] = p.copy(email = it) },
                                    label = { Text(stringResource(R.string.email_label)) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                    OutlinedButton(onClick = { parentDrafts.add(ParentDraftUi("", "", false)) }) {
                        Text(stringResource(R.string.add_parent))
                    }
                }

                3 -> {
                    Text(stringResource(R.string.wizard_step_3), style = MaterialTheme.typography.titleMedium)
                    childDrafts.forEachIndexed { idx, c ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = c.name,
                                    onValueChange = { childDrafts[idx] = c.copy(name = it) },
                                    label = { Text(stringResource(R.string.name_label)) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = c.email,
                                    onValueChange = { childDrafts[idx] = c.copy(email = it) },
                                    label = { Text(stringResource(R.string.email_label)) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = c.initialBalance,
                                        onValueChange = { childDrafts[idx] = c.copy(initialBalance = it) },
                                        label = { Text(stringResource(R.string.initial_balance_label)) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedTextField(
                                        value = c.weeklyAmount,
                                        onValueChange = { childDrafts[idx] = c.copy(weeklyAmount = it) },
                                        label = { Text(stringResource(R.string.weekly_amount_label)) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Text(stringResource(R.string.weekly_day_label), style = MaterialTheme.typography.labelMedium)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    WeekDays.SUN_TO_SAT_ISO_ORDER.forEach { isoDay ->
                                        FilterChip(
                                            selected = c.weeklyDay == isoDay,
                                            onClick = { childDrafts[idx] = c.copy(weeklyDay = isoDay) },
                                            label = { Text(dayShortLabel(isoDay)) },
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(stringResource(R.string.weekly_enabled_label))
                                    Switch(
                                        checked = c.weeklyEnabled,
                                        onCheckedChange = { childDrafts[idx] = c.copy(weeklyEnabled = it) },
                                    )
                                }
                                OutlinedButton(onClick = {
                                    avatarTargetIndex = idx
                                    imagePicker.launch("image/*")
                                }) {
                                    Text(
                                        if (c.avatarBase64 != null) "✓ ${stringResource(R.string.choose_photo)}"
                                        else stringResource(R.string.choose_photo)
                                    )
                                }
                            }
                        }
                    }
                    OutlinedButton(onClick = {
                        childDrafts.add(ChildDraftUi("", "", "0", "50", BuildConfig.DEFAULT_WEEKLY_DAY, true))
                    }) {
                        Text(stringResource(R.string.add_child))
                    }
                }

                4 -> {
                    Text(stringResource(R.string.apps_script_guide_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.apps_script_guide_body), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { openSpreadsheetInBrowser(context, spreadsheetId) }) {
                        Text(stringResource(R.string.open_sheet))
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (step > 1) {
                    OutlinedButton(onClick = { step-- }) {
                        Text(stringResource(R.string.back))
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }
                if (step < 4) {
                    Button(
                        enabled = !isInitializing,
                        onClick = {
                        val error = when (step) {
                            1 -> {
                                val tzOk = runCatching { ZoneId.of(timezone.trim()) }.isSuccess
                                when {
                                    currencyCode.isBlank() || currencySymbol.isBlank() -> "Enter a currency code and symbol."
                                    !tzOk -> "Invalid timezone (e.g. Asia/Jerusalem)."
                                    triggerHour.toIntOrNull()?.let { it in 0..23 } != true -> "Trigger hour must be 0–23."
                                    else -> null
                                }
                            }
                            2 -> {
                                val nonBlank = parentDrafts.filter { it.email.isNotBlank() }
                                val invalid = nonBlank.any { !FormValidator.isValidEmail(it.email) }
                                val normalizedSignedIn = signedInEmail.trim().lowercase()
                                val includesSelf = nonBlank.any { it.email.trim().lowercase() == normalizedSignedIn }
                                val duplicates = nonBlank.map { it.email.trim().lowercase() }.distinct().size != nonBlank.size
                                when {
                                    nonBlank.isEmpty() -> "Add at least one parent email."
                                    invalid -> "Fix invalid parent email address(es)."
                                    duplicates -> "Duplicate parent emails are not allowed."
                                    !includesSelf -> "Include your signed-in email ($signedInEmail) so you keep access."
                                    else -> null
                                }
                            }
                            3 -> {
                                val named = childDrafts.filter { it.name.isNotBlank() }
                                val invalidEmail = named.any { it.email.isNotBlank() && !FormValidator.isValidEmail(it.email) }
                                val nonBlankEmails = named.map { it.email.trim().lowercase() }.filter { it.isNotEmpty() }
                                val dupEmails = nonBlankEmails.distinct().size != nonBlankEmails.size
                                val badAmount = named.any {
                                    FormValidator.parseNonNegativeAmount(it.initialBalance) == null ||
                                        FormValidator.parseNonNegativeAmount(it.weeklyAmount) == null
                                }
                                when {
                                    named.isEmpty() -> "Add at least one child."
                                    invalidEmail -> "Fix invalid child email address(es)."
                                    dupEmails -> "Duplicate child emails are not allowed."
                                    badAmount -> "Enter valid non-negative balances and weekly amounts."
                                    else -> null
                                }
                            }
                            else -> null
                        }
                        if (error != null) onMessage(error) else step++
                    }) {
                        Text(stringResource(R.string.next))
                    }
                } else {
                    Button(
                        enabled = !isInitializing,
                        onClick = {
                        val validParents = parentDrafts
                            .filter { it.email.isNotBlank() && FormValidator.isValidEmail(it.email) }
                            .map {
                                WizardParentDraft(
                                    name = it.name.ifBlank { it.email.substringBefore("@") },
                                    email = it.email.trim().lowercase(),
                                    isPrimary = it.isPrimary,
                                )
                            }
                        if (validParents.none { it.email == signedInEmail.trim().lowercase() }) {
                            onMessage("Include your signed-in email ($signedInEmail) as a parent.")
                            return@Button
                        }
                        val validChildren = childDrafts
                            .filter { it.name.isNotBlank() }
                            .map {
                                WizardChildDraft(
                                    name = it.name.trim(),
                                    email = it.email.trim().lowercase(),
                                    initialBalance = FormValidator.parseNonNegativeAmount(it.initialBalance) ?: BigDecimal.ZERO,
                                    weeklyAmount = FormValidator.parseNonNegativeAmount(it.weeklyAmount) ?: BigDecimal.ZERO,
                                    weeklyDay = it.weeklyDay,
                                    weeklyEnabled = it.weeklyEnabled,
                                    avatarMimeType = if (it.avatarBase64 != null) AvatarCompressor.MIME_WEBP else null,
                                    avatarBase64 = it.avatarBase64,
                                )
                            }
                        onInitialize(
                            WizardInitInput(
                                currencyCode = currencyCode.trim().ifBlank { "ILS" },
                                currencySymbol = currencySymbol.trim().ifBlank { "₪" },
                                timezone = timezone.trim().ifBlank { "Asia/Jerusalem" },
                                weeklyTriggerHour = triggerHour.toIntOrNull()?.coerceIn(0, 23) ?: 0,
                                parents = validParents,
                                children = validChildren,
                            )
                        )
                    }) {
                        Text(
                            if (isInitializing) "${stringResource(R.string.initialize_sheet_btn)}…"
                            else stringResource(R.string.initialize_sheet_btn)
                        )
                    }
                }
            }
        }
    }
}
