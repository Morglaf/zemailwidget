package com.zemailwidget.ui.preview

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zemailwidget.data.EmailPreview
import com.zemailwidget.data.MailAction
import com.zemailwidget.data.SecureStore
import com.zemailwidget.imap.ImapClient
import com.zemailwidget.widget.EmailActionReceiver
import com.zemailwidget.widget.EmailWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

class EmailPreviewActivity : ComponentActivity() {

    private var appWidgetIdForNotify = -1
    private var pendingListNotify = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val appWidgetId = intent.getIntExtra(EmailActionReceiver.EXTRA_APP_WIDGET_ID, -1)
        val uid = intent.getLongExtra(EmailActionReceiver.EXTRA_UID, -1L)
        val folder = intent.getStringExtra(EmailActionReceiver.EXTRA_FOLDER).orEmpty()
        appWidgetIdForNotify = appWidgetId

        if (appWidgetId < 0 || uid < 0L || folder.isBlank()) {
            dismissToLauncher()
            return
        }

        val config = SecureStore(this).load(appWidgetId)
        if (!config.isReady()) {
            Toast.makeText(this, "Widget non configuré", Toast.LENGTH_SHORT).show()
            dismissToLauncher()
            return
        }

        val textSp = config.listTextSizeSp.coerceIn(10, 20)

        setContent {
            MaterialTheme(typography = previewTypography(textSp)) {
                BackHandler { dismissToLauncher() }
                PreviewScreen(
                    loadPreview = { ImapClient().fetchPreview(config, uid, folder) },
                    actions = listOf(
                        config.primaryAction,
                        config.secondaryAction,
                        config.tertiaryAction
                    ).filter { it != MailAction.NONE }.distinct(),
                    onAction = { action ->
                        val ok = withContext(Dispatchers.IO) {
                            EmailActionReceiver.executeMailAction(
                                applicationContext,
                                appWidgetId,
                                uid,
                                folder,
                                action,
                                notifyUi = false
                            )
                        }
                        if (ok) pendingListNotify = true
                    },
                    onDismiss = { dismissToLauncher() }
                )
            }
        }
    }

    private fun dismissToLauncher() {
        finish()
        overridePendingTransition(0, 0)
        if (pendingListNotify && appWidgetIdForNotify >= 0) {
            val id = appWidgetIdForNotify
            pendingListNotify = false
            // Après retour au launcher (même page), une seule mise à jour partielle des lignes.
            Handler(Looper.getMainLooper()).postDelayed({
                EmailWidgetProvider.refreshRows(applicationContext, id)
            }, 150L)
        }
    }
}

private fun previewTypography(baseSp: Int): Typography {
    val base = baseSp.toFloat()
    val default = Typography()
    return default.copy(
        titleMedium = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            fontSize = (base + 3).sp,
            lineHeight = (base + 8).sp
        ),
        bodyMedium = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = base.sp,
            lineHeight = (base + 6).sp
        ),
        bodySmall = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = (base - 2).coerceAtLeast(10f).sp,
            lineHeight = (base + 2).sp
        )
    )
}

@Composable
private fun PreviewScreen(
    loadPreview: suspend () -> EmailPreview,
    actions: List<MailAction>,
    onAction: suspend (MailAction) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var acting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<EmailPreview?>(null) }

    LaunchedEffect(Unit) {
        loading = true
        error = null
        val result = withContext(Dispatchers.IO) {
            runCatching { loadPreview() }
        }
        loading = false
        result.onSuccess { preview = it }
            .onFailure { error = it.message?.take(160) ?: "Impossible de charger l'aperçu" }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = onDismiss
                )
        )

        Surface(
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when {
                    loading -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator()
                        }
                        Text("Chargement de l'aperçu…")
                    }
                    error != null -> {
                        Text(error!!, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                            Text("Fermer")
                        }
                    }
                    preview != null -> {
                        val mail = preview!!
                        Text(mail.subject, style = MaterialTheme.typography.titleMedium)
                        val meta = buildList {
                            if (mail.folder.isNotBlank()) add(mail.folder)
                            if (mail.from.isNotBlank()) add(mail.from)
                            if (mail.dateMillis > 0L) {
                                add(
                                    DateFormat.format("dd/MM/yyyy HH:mm", Date(mail.dateMillis))
                                        .toString()
                                )
                            }
                        }.joinToString(" · ")
                        if (meta.isNotBlank()) {
                            Text(
                                meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            mail.bodyPreview,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                        )

                        if (actions.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                actions.forEach { action ->
                                    OutlinedButton(
                                        onClick = {
                                            if (acting) return@OutlinedButton
                                            acting = true
                                            scope.launch {
                                                runCatching { onAction(action) }
                                                acting = false
                                                onDismiss()
                                            }
                                        },
                                        enabled = !acting,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(labelFor(action))
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !acting
                        ) {
                            Text("Fermer")
                        }
                    }
                }
            }
        }
    }
}

private fun labelFor(action: MailAction): String {
    return when (action) {
        MailAction.MOVE -> "Move"
        MailAction.ARCHIVE -> "Archive"
        MailAction.DELETE -> "Delete"
        MailAction.NONE -> ""
    }
}
