package com.familyallowance.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.familyallowance.app.BuildConfig
import com.familyallowance.app.R
import com.familyallowance.app.data.local.AiAssistantPromptBuilder
import com.familyallowance.app.data.local.AppLanguage
import com.familyallowance.app.data.local.FamilyConfigPort
import com.familyallowance.app.domain.math.MoneyFormatter
import com.familyallowance.app.domain.math.WeekDays
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.FamilySnapshot
import com.familyallowance.app.domain.model.MemberStatus
import com.familyallowance.app.domain.model.ParentMember
import com.familyallowance.app.domain.model.SpendCategory
import com.familyallowance.app.domain.usecase.AvatarCompressor
import com.familyallowance.app.domain.usecase.FormValidator
import com.familyallowance.app.ui.components.ChildAvatar
import com.familyallowance.app.ui.components.QrCodeDialog
import com.familyallowance.app.ui.components.dayShortLabel
import com.familyallowance.app.ui.components.openSpreadsheetInBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FamilySettingsScreen(
    snapshot: FamilySnapshot,
    currentLanguage: AppLanguage,
    onBack: () -> Unit,
    onAddParent: (name: String, email: String) -> Unit,
    onDeactivateParent: (ParentMember) -> Unit,
    onAddChild: (name: String, email: String, weeklyAmount: BigDecimal, weeklyDay: Int, weeklyEnabled: Boolean) -> Unit,
    onUpdateChild: (ChildMember, name: String, email: String, weeklyAmount: BigDecimal, weeklyDay: Int, weeklyEnabled: Boolean) -> Unit,
    onSetChildArchived: (ChildMember, Boolean) -> Unit,
    onUpdateChildAvatar: (ChildMember, String) -> Unit,
    onAddCategory: (labelEn: String, labelHe: String) -> Unit,
    onUpdateCategory: (SpendCategory, labelEn: String, labelHe: String, isActive: Boolean, sortOrder: Int) -> Unit,
    onSwapCategoryOrder: (SpendCategory, SpendCategory) -> Unit,
    onUpdateCurrency: (code: String, symbol: String) -> Unit,
    onChangeLanguage: (AppLanguage) -> Unit,
    onChangeSheet: () -> Unit,
    onSignOut: () -> Unit,
    onMessage: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copiedMessage = stringResource(R.string.copied_to_clipboard)
    val isHebrew = LocalConfiguration.current.locales[0]?.language?.let { it == "iw" || it == "he" } == true

    var showQrDialog by remember { mutableStateOf(false) }
    var showAddParentDialog by remember { mutableStateOf(false) }
    var removeParentTarget by remember { mutableStateOf<ParentMember?>(null) }
    var editingChild by remember { mutableStateOf<ChildMember?>(null) }
    var showAddChildDialog by remember { mutableStateOf(false) }
    var showAddCategoryDialog by remember { mutableStateOf(false) }

    var avatarTargetChildId by rememberSaveable { mutableStateOf<String?>(null) }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val targetId = avatarTargetChildId
        val target = snapshot.children.firstOrNull { it.childId == targetId }
        if (uri != null && target != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        AvatarCompressor.decodeAndCompress(context, uri)
                    }
                }.onSuccess { compressed ->
                    onUpdateChildAvatar(target, compressed.base64)
                }.onFailure { err ->
                    onMessage(err.message ?: "Could not process selected photo")
                }
            }
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val content = FamilyConfigPort.exportConfigJson(snapshot.spreadsheetId)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
                            ?: error("Could not open output file")
                    }
                }.onFailure { err ->
                    onMessage(err.message ?: "Export failed")
                }
            }
        }
    }

    var currencyCode by remember(snapshot.settings.currencyCode) { mutableStateOf(snapshot.settings.currencyCode) }
    var currencySymbol by remember(snapshot.settings.currencySymbol) { mutableStateOf(snapshot.settings.currencySymbol) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Parents
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.section_parents), style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = stringResource(R.string.sharing_reminder),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val activeParents = snapshot.parents.filter { it.status == MemberStatus.ACTIVE }
                        activeParents.forEach { parent ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(parent.name, style = MaterialTheme.typography.bodyLarge)
                                    Text(parent.email, style = MaterialTheme.typography.bodySmall)
                                }
                                if (activeParents.size > 1) {
                                    TextButton(onClick = { removeParentTarget = parent }) {
                                        Text(stringResource(R.string.remove_parent))
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { showAddParentDialog = true }) {
                                Text(stringResource(R.string.add_parent))
                            }
                            OutlinedButton(onClick = { openSpreadsheetInBrowser(context, snapshot.spreadsheetId) }) {
                                Text(stringResource(R.string.open_sheet_share))
                            }
                        }
                    }
                }
            }

            // Children
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.section_children), style = MaterialTheme.typography.titleMedium)
                        snapshot.children.forEach { child ->
                            val isArchived = child.status == ChildStatus.ARCHIVED
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                ChildAvatar(
                                    name = child.name,
                                    avatar = snapshot.avatarsByChildId[child.childId],
                                    size = 40.dp,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isArchived) "${child.name} (${stringResource(R.string.archived_badge)})" else child.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    Text(child.email.ifBlank { "—" }, style = MaterialTheme.typography.bodySmall)
                                }
                                IconButton(onClick = {
                                    avatarTargetChildId = child.childId
                                    avatarPicker.launch("image/*")
                                }) {
                                    Icon(Icons.Default.PhotoCamera, contentDescription = stringResource(R.string.choose_photo))
                                }
                                IconButton(onClick = { editingChild = child }) {
                                    Icon(Icons.Default.Edit, contentDescription = null)
                                }
                                TextButton(onClick = { onSetChildArchived(child, !isArchived) }) {
                                    Text(
                                        if (isArchived) stringResource(R.string.restore_child)
                                        else stringResource(R.string.archive_child)
                                    )
                                }
                            }
                            HorizontalDivider()
                        }
                        Button(onClick = { showAddChildDialog = true }) {
                            Text(stringResource(R.string.add_child))
                        }
                    }
                }
            }

            // Categories
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.section_categories), style = MaterialTheme.typography.titleMedium)
                        snapshot.categories.forEachIndexed { index, cat ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(cat.localizedLabel(isHebrew), modifier = Modifier.weight(1f))
                                if (index > 0) {
                                    IconButton(onClick = {
                                        val prev = snapshot.categories[index - 1]
                                        onSwapCategoryOrder(cat, prev)
                                    }) {
                                        Icon(Icons.Default.ArrowUpward, contentDescription = null)
                                    }
                                }
                                if (index < snapshot.categories.lastIndex) {
                                    IconButton(onClick = {
                                        val next = snapshot.categories[index + 1]
                                        onSwapCategoryOrder(cat, next)
                                    }) {
                                        Icon(Icons.Default.ArrowDownward, contentDescription = null)
                                    }
                                }
                                Switch(
                                    checked = cat.isActive,
                                    onCheckedChange = { active ->
                                        onUpdateCategory(cat, cat.labelEn, cat.labelHe, active, cat.sortOrder)
                                    },
                                )
                            }
                        }
                        Button(onClick = { showAddCategoryDialog = true }) {
                            Text(stringResource(R.string.add_category))
                        }
                    }
                }
            }

            // Currency
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.section_currency), style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("ILS" to "₪", "USD" to "$", "EUR" to "€").forEach { (code, sym) ->
                                FilterChip(
                                    selected = currencyCode == code && currencySymbol == sym,
                                    onClick = {
                                        currencyCode = code
                                        currencySymbol = sym
                                    },
                                    label = { Text("$code ($sym)") },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = currencyCode,
                                onValueChange = { currencyCode = it },
                                label = { Text(stringResource(R.string.currency_code_label)) },
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = currencySymbol,
                                onValueChange = { currencySymbol = it },
                                label = { Text(stringResource(R.string.currency_symbol_label)) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Button(
                            onClick = { onUpdateCurrency(currencyCode, currencySymbol) },
                            enabled = currencyCode.isNotBlank() && currencySymbol.isNotBlank(),
                        ) {
                            Text(stringResource(R.string.save))
                        }
                    }
                }
            }

            // Language
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.section_language), style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = currentLanguage == AppLanguage.SYSTEM,
                                onClick = { onChangeLanguage(AppLanguage.SYSTEM) },
                                label = { Text(stringResource(R.string.lang_system)) },
                            )
                            FilterChip(
                                selected = currentLanguage == AppLanguage.ENGLISH,
                                onClick = { onChangeLanguage(AppLanguage.ENGLISH) },
                                label = { Text(stringResource(R.string.lang_english)) },
                            )
                            FilterChip(
                                selected = currentLanguage == AppLanguage.HEBREW,
                                onClick = { onChangeLanguage(AppLanguage.HEBREW) },
                                label = { Text(stringResource(R.string.lang_hebrew)) },
                            )
                        }
                    }
                }
            }

            // AI Assistant (Instinct)
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.section_ai_assistant), style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = stringResource(R.string.ai_assistant_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val prompt = AiAssistantPromptBuilder.buildPrompt(snapshot)
                                cm.setPrimaryClip(ClipData.newPlainText("Instinct AI Instructions", prompt))
                                onMessage(copiedMessage)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.copy_ai_assistant_prompt))
                        }
                    }
                }
            }

            // Share & Account
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.section_share), style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { showQrDialog = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.show_qr_code))
                        }
                        OutlinedButton(
                            onClick = { exportJsonLauncher.launch("family-config.json") },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.export_config_json))
                        }
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Sheet ID", snapshot.spreadsheetId))
                                onMessage(copiedMessage)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.copy_sheet_id))
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        OutlinedButton(onClick = onChangeSheet, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.change_sheet))
                        }
                        TextButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.sign_out), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showQrDialog) {
        QrCodeDialog(spreadsheetId = snapshot.spreadsheetId, onDismiss = { showQrDialog = false })
    }

    if (showAddParentDialog) {
        AddParentDialog(
            onDismiss = { showAddParentDialog = false },
            onSave = { name, email ->
                showAddParentDialog = false
                onAddParent(name, email)
            },
        )
    }

    removeParentTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeParentTarget = null },
            title = { Text(stringResource(R.string.remove_parent)) },
            text = { Text("${target.name} (${target.email})") },
            confirmButton = {
                TextButton(
                    onClick = {
                        removeParentTarget = null
                        onDeactivateParent(target)
                    },
                ) {
                    Text(stringResource(R.string.remove_parent), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { removeParentTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showAddChildDialog) {
        ChildEditorDialog(
            initial = null,
            onDismiss = { showAddChildDialog = false },
            onSave = { name, email, amount, day, enabled ->
                showAddChildDialog = false
                onAddChild(name, email, amount, day, enabled)
            },
        )
    }

    editingChild?.let { child ->
        ChildEditorDialog(
            initial = child,
            onDismiss = { editingChild = null },
            onSave = { name, email, amount, day, enabled ->
                editingChild = null
                onUpdateChild(child, name, email, amount, day, enabled)
            },
        )
    }

    if (showAddCategoryDialog) {
        AddCategoryDialog(
            onDismiss = { showAddCategoryDialog = false },
            onSave = { en, he ->
                showAddCategoryDialog = false
                onAddCategory(en, he)
            },
        )
    }
}

@Composable
private fun AddParentDialog(
    onDismiss: () -> Unit,
    onSave: (name: String, email: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    val valid = FormValidator.isValidEmail(email)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_parent)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.name_label)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text(stringResource(R.string.email_label)) },
                    isError = email.isNotBlank() && !valid,
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, email) }, enabled = valid) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChildEditorDialog(
    initial: ChildMember?,
    onDismiss: () -> Unit,
    onSave: (name: String, email: String, weeklyAmount: BigDecimal, weeklyDay: Int, weeklyEnabled: Boolean) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var email by remember { mutableStateOf(initial?.email.orEmpty()) }
    var weeklyAmount by remember {
        mutableStateOf(initial?.let { MoneyFormatter.formatPlainNumber(it.weeklyAmount) } ?: "50.00")
    }
    var weeklyDay by remember { mutableIntStateOf(initial?.weeklyDay ?: BuildConfig.DEFAULT_WEEKLY_DAY) }
    var weeklyEnabled by remember { mutableStateOf(initial?.weeklyEnabled ?: true) }

    val parsedAmount = FormValidator.parseNonNegativeAmount(weeklyAmount)
    val emailOk = email.isBlank() || FormValidator.isValidEmail(email)
    val canSave = name.isNotBlank() && parsedAmount != null && emailOk

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) stringResource(R.string.add_child) else initial.name) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.name_label)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text(stringResource(R.string.email_label)) },
                    isError = !emailOk,
                    singleLine = true,
                )
                OutlinedTextField(
                    value = weeklyAmount,
                    onValueChange = { weeklyAmount = it },
                    label = { Text(stringResource(R.string.weekly_amount_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = parsedAmount == null,
                    singleLine = true,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    WeekDays.SUN_TO_SAT_ISO_ORDER.forEach { isoDay ->
                        FilterChip(
                            selected = weeklyDay == isoDay,
                            onClick = { weeklyDay = isoDay },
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
                    Switch(checked = weeklyEnabled, onCheckedChange = { weeklyEnabled = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { parsedAmount?.let { onSave(name, email, it, weeklyDay, weeklyEnabled) } },
                enabled = canSave,
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun AddCategoryDialog(
    onDismiss: () -> Unit,
    onSave: (labelEn: String, labelHe: String) -> Unit,
) {
    var en by remember { mutableStateOf("") }
    var he by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_category)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = en,
                    onValueChange = { en = it },
                    label = { Text(stringResource(R.string.label_en_label)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = he,
                    onValueChange = { he = it },
                    label = { Text(stringResource(R.string.label_he_label)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(en, he) }, enabled = en.isNotBlank()) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
