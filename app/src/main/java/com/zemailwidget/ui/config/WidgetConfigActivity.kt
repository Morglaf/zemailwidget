package com.zemailwidget.ui.config

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.zemailwidget.data.ImapSecurity
import com.zemailwidget.data.MailAction
import com.zemailwidget.data.SecureStore
import com.zemailwidget.data.WidgetConfig
import com.zemailwidget.imap.ImapClient
import com.zemailwidget.widget.EmailWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WidgetConfigActivity : ComponentActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setResult(Activity.RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val store = SecureStore(this)
        val initial = store.load(appWidgetId)

        setContent {
            MaterialTheme {
                ConfigScreen(
                    initial = initial,
                    onSave = { config ->
                        store.save(appWidgetId, config.copy(configured = true))
                        EmailWidgetProvider.refreshWidget(this, appWidgetId)

                        val result = Intent().putExtra(
                            AppWidgetManager.EXTRA_APPWIDGET_ID,
                            appWidgetId
                        )
                        setResult(Activity.RESULT_OK, result)
                        finish()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfigScreen(
    initial: WidgetConfig,
    onSave: (WidgetConfig) -> Unit
) {
    val scope = rememberCoroutineScope()

    var host by remember { mutableStateOf(initial.host) }
    var port by remember { mutableStateOf(initial.port.toString()) }
    var security by remember { mutableStateOf(initial.security) }
    var username by remember { mutableStateOf(initial.username) }
    var password by remember { mutableStateOf(initial.password) }
    var sourceFolders by remember {
        mutableStateOf(
            initial.sourceFoldersEffective().ifEmpty { listOf("INBOX") }
        )
    }
    var destinationFolder by remember { mutableStateOf(initial.destinationFolder) }
    var archiveFolder by remember { mutableStateOf(initial.archiveFolder) }
    var maxLines by remember { mutableStateOf(initial.maxLines.toString()) }
    var subjectMaxLines by remember { mutableStateOf(initial.subjectMaxLines.toString()) }
    var listTextSizeSp by remember { mutableStateOf(initial.listTextSizeSp.toString()) }
    var showSender by remember { mutableStateOf(initial.showSender) }
    var showDate by remember { mutableStateOf(initial.showDate) }
    var showFolderTitle by remember { mutableStateOf(initial.showFolderTitle) }
    var showFolderInItem by remember { mutableStateOf(initial.showFolderInItem) }
    var textColorHex by remember {
        mutableStateOf(String.format("%08X", initial.textColorArgb))
    }
    var backgroundColorHex by remember {
        mutableStateOf(String.format("%08X", initial.backgroundColorArgb))
    }
    var primaryAction by remember { mutableStateOf(initial.primaryAction) }
    var secondaryAction by remember { mutableStateOf(initial.secondaryAction) }
    var tertiaryAction by remember { mutableStateOf(initial.tertiaryAction) }
    var error by remember { mutableStateOf<String?>(null) }
    var folders by remember { mutableStateOf<List<String>>(emptyList()) }
    var foldersLoading by remember { mutableStateOf(false) }
    var foldersInfo by remember { mutableStateOf<String?>(null) }

    fun currentImapConfigOrNull(): WidgetConfig? {
        val parsedPort = port.toIntOrNull() ?: return null
        if (host.isBlank() || username.isBlank() || password.isBlank()) return null
        return WidgetConfig(
            host = host.trim(),
            port = parsedPort,
            security = security,
            username = username.trim(),
            password = password,
            sourceFolders = sourceFolders,
            destinationFolder = destinationFolder.trim().ifBlank { "INBOX" },
            archiveFolder = archiveFolder.trim().ifBlank { "Archive" }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Configuration ZEmail") })
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Compte IMAP", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                label = { Text("Serveur") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = port,
                onValueChange = { port = it.filter(Char::isDigit).take(5) },
                label = { Text("Port") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            SecurityPicker(security) { security = it }
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Identifiant") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Mot de passe / app password") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation()
            )

            OutlinedButton(
                onClick = {
                    val imap = currentImapConfigOrNull()
                    if (imap == null) {
                        error = "Renseigne serveur, port, identifiant et mot de passe avant"
                        return@OutlinedButton
                    }
                    error = null
                    foldersInfo = null
                    foldersLoading = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { ImapClient().listFolders(imap) }
                        }
                        foldersLoading = false
                        result.onSuccess { list ->
                            folders = list
                            foldersInfo = if (list.isEmpty()) {
                                "Aucun dossier renvoyé par le serveur"
                            } else {
                                "${list.size} dossier(s) — choisis sources / move / archive"
                            }
                        }.onFailure { err ->
                            folders = emptyList()
                            error = err.message?.take(160) ?: "Impossible de lister les dossiers"
                        }
                    }
                },
                enabled = !foldersLoading,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (foldersLoading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Text("Connexion IMAP…")
                    }
                } else {
                    Text("Lister les dossiers IMAP")
                }
            }

            if (foldersInfo != null) {
                Text(foldersInfo!!, style = MaterialTheme.typography.bodySmall)
            }

            Text("Dossiers sources", style = MaterialTheme.typography.titleMedium)
            sourceFolders.forEachIndexed { index, folder ->
                SourceFolderRow(
                    value = folder,
                    options = folders,
                    canRemove = sourceFolders.size > 1,
                    onChange = { value ->
                        sourceFolders = sourceFolders.toMutableList().also { it[index] = value }
                    },
                    onRemove = {
                        sourceFolders = sourceFolders.toMutableList().also { it.removeAt(index) }
                    }
                )
            }
            OutlinedButton(
                onClick = {
                    val next = folders.firstOrNull { candidate ->
                        sourceFolders.none { it.equals(candidate, ignoreCase = true) }
                    } ?: "INBOX"
                    sourceFolders = sourceFolders + next
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.size(8.dp))
                Text("Ajouter un dossier source")
            }

            if (folders.isNotEmpty()) {
                FolderPicker(
                    label = "Dossier destination (MOVE)",
                    value = destinationFolder,
                    options = folders,
                    onChange = { destinationFolder = it }
                )
                FolderPicker(
                    label = "Dossier archive (ARCHIVE)",
                    value = archiveFolder,
                    options = folders,
                    onChange = { archiveFolder = it }
                )
            } else {
                OutlinedTextField(
                    value = destinationFolder,
                    onValueChange = { destinationFolder = it },
                    label = { Text("Dossier destination (MOVE)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = archiveFolder,
                    onValueChange = { archiveFolder = it },
                    label = { Text("Dossier archive (ARCHIVE)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text("Affichage", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = maxLines,
                onValueChange = { maxLines = it.filter(Char::isDigit).take(2) },
                label = { Text("Nombre de mails affichés") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            OutlinedTextField(
                value = subjectMaxLines,
                onValueChange = { subjectMaxLines = it.filter(Char::isDigit).take(1) },
                label = { Text("Lignes max du titre (liste)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            OutlinedTextField(
                value = listTextSizeSp,
                onValueChange = { listTextSizeSp = it.filter(Char::isDigit).take(2) },
                label = { Text("Taille police liste (sp, 10–20)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            SwitchRow("Afficher l'expéditeur", showSender) { showSender = it }
            SwitchRow("Afficher la date", showDate) { showDate = it }
            SwitchRow("Afficher le titre des dossiers", showFolderTitle) { showFolderTitle = it }
            SwitchRow("Afficher le dossier sur chaque mail", showFolderInItem) { showFolderInItem = it }
            OutlinedTextField(
                value = textColorHex,
                onValueChange = { textColorHex = it.filter(::isHex).take(8).uppercase() },
                label = { Text("Couleur texte AARRGGBB") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = backgroundColorHex,
                onValueChange = { backgroundColorHex = it.filter(::isHex).take(8).uppercase() },
                label = { Text("Couleur fond AARRGGBB (00000000 = transparent)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(8.dp))
            Text("Actions", style = MaterialTheme.typography.titleMedium)
            Text("Tap sur le mail = aperçu · boutons encadrés = actions")
            ActionPicker("Bouton 1", primaryAction) { primaryAction = it }
            ActionPicker("Bouton 2", secondaryAction) { secondaryAction = it }
            ActionPicker("Bouton 3", tertiaryAction) { tertiaryAction = it }

            Text(
                "MOVE → destination · ARCHIVE → archive · sync via refresh widget.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (error != null) {
                Text(error!!, color = MaterialTheme.colorScheme.error)
            }

            Button(
                onClick = {
                    val parsedPort = port.toIntOrNull()
                    val parsedLines = maxLines.toIntOrNull()
                    val parsedSubjectLines = subjectMaxLines.toIntOrNull()
                    val parsedTextSize = listTextSizeSp.toIntOrNull()
                    val textColor = parseColor(textColorHex)
                    val bgColor = parseColor(backgroundColorHex)
                    val cleanedSources = sourceFolders
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()

                    when {
                        host.isBlank() -> error = "Serveur requis"
                        parsedPort == null -> error = "Port invalide"
                        username.isBlank() -> error = "Identifiant requis"
                        password.isBlank() -> error = "Mot de passe requis"
                        cleanedSources.isEmpty() -> error = "Au moins un dossier source"
                        destinationFolder.isBlank() -> error = "Dossier MOVE requis"
                        archiveFolder.isBlank() -> error = "Dossier ARCHIVE requis"
                        parsedLines == null || parsedLines !in 1..EmailWidgetProvider.MAX_ROWS ->
                            error = "Mails affichés: 1 à ${EmailWidgetProvider.MAX_ROWS}"
                        parsedSubjectLines == null || parsedSubjectLines !in 1..6 ->
                            error = "Lignes titre: 1 à 6"
                        parsedTextSize == null || parsedTextSize !in 10..20 ->
                            error = "Taille police: 10 à 20"
                        textColor == null -> error = "Couleur texte invalide"
                        bgColor == null -> error = "Couleur fond invalide"
                        else -> {
                            error = null
                            onSave(
                                WidgetConfig(
                                    host = host.trim(),
                                    port = parsedPort,
                                    security = security,
                                    username = username.trim(),
                                    password = password,
                                    sourceFolders = cleanedSources,
                                    destinationFolder = destinationFolder.trim(),
                                    archiveFolder = archiveFolder.trim(),
                                    maxLines = parsedLines,
                                    subjectMaxLines = parsedSubjectLines,
                                    listTextSizeSp = parsedTextSize,
                                    showSender = showSender,
                                    showDate = showDate,
                                    showFolderTitle = showFolderTitle,
                                    showFolderInItem = showFolderInItem,
                                    textColorArgb = textColor,
                                    backgroundColorArgb = bgColor,
                                    primaryAction = primaryAction,
                                    secondaryAction = secondaryAction,
                                    tertiaryAction = tertiaryAction,
                                    configured = true
                                )
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Enregistrer")
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SecurityPicker(value: ImapSecurity, onChange: (ImapSecurity) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = value.name,
            onValueChange = {},
            readOnly = true,
            label = { Text("Sécurité") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ImapSecurity.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.name) },
                    onClick = {
                        onChange(option)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun SourceFolderRow(
    value: String,
    options: List<String>,
    canRemove: Boolean,
    onChange: (String) -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (options.isNotEmpty()) {
            FolderPicker(
                label = "Dossier source",
                value = value,
                options = options,
                onChange = onChange,
                modifier = Modifier.weight(1f)
            )
        } else {
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                label = { Text("Dossier source") },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
        }
        if (canRemove) {
            IconButton(onClick = onRemove) {
                Icon(Icons.Default.Delete, contentDescription = "Retirer")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderPicker(
    label: String,
    value: String,
    options: List<String>,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryEditable)
                .fillMaxWidth(),
            singleLine = true
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        onChange(option)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun ActionPicker(label: String, value: MailAction, onChange: (MailAction) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MailAction.entries.forEach { action ->
                FilterChip(
                    selected = value == action,
                    onClick = { onChange(action) },
                    label = { Text(action.name) }
                )
            }
        }
    }
}

private fun isHex(c: Char): Boolean {
    return c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
}

private fun parseColor(hex: String): Int? {
    if (hex.length != 8) return null
    return hex.toLongOrNull(16)?.toInt()
}
