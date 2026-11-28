package com.zemailwidget.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.zemailwidget.data.EmailCache
import com.zemailwidget.data.MailAction
import com.zemailwidget.data.SecureStore
import com.zemailwidget.imap.ImapClient
import com.zemailwidget.sync.ImapSyncWorker
import com.zemailwidget.ui.preview.EmailPreviewActivity
import kotlin.concurrent.thread

class EmailActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appWidgetId = intent.getIntExtra(EXTRA_APP_WIDGET_ID, -1)
            .takeIf { it >= 0 }
            ?: intent.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
        val uid = intent.getLongExtra(EXTRA_UID, -1L)
        val folder = intent.getStringExtra(EXTRA_FOLDER).orEmpty()
        if (appWidgetId < 0 || uid < 0L || folder.isBlank()) return

        val actionSlot = when {
            intent.hasExtra(EmailRemoteViewsFactory.EXTRA_ACTION_SLOT) ->
                intent.getIntExtra(
                    EmailRemoteViewsFactory.EXTRA_ACTION_SLOT,
                    EmailRemoteViewsFactory.ACTION_SLOT_PRIMARY
                )
            intent.getBooleanExtra(EmailRemoteViewsFactory.EXTRA_IS_SECONDARY, false) ->
                EmailRemoteViewsFactory.ACTION_SLOT_SECONDARY
            else -> EmailRemoteViewsFactory.ACTION_SLOT_PRIMARY
        }

        if (actionSlot == EmailRemoteViewsFactory.ACTION_SLOT_PREVIEW) {
            val previewIntent = Intent(context, EmailPreviewActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                putExtra(EXTRA_APP_WIDGET_ID, appWidgetId)
                putExtra(EXTRA_UID, uid)
                putExtra(EXTRA_FOLDER, folder)
            }
            context.startActivity(previewIntent)
            return
        }

        val pendingResult = goAsync()
        thread {
            try {
                handleAction(context.applicationContext, appWidgetId, uid, folder, actionSlot)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun handleAction(
        context: Context,
        appWidgetId: Int,
        uid: Long,
        folder: String,
        actionSlot: Int
    ) {
        val store = SecureStore(context)
        val config = store.load(appWidgetId)
        if (!config.isReady()) {
            showToast(context, "Widget non configuré")
            return
        }

        val mailAction = when (actionSlot) {
            EmailRemoteViewsFactory.ACTION_SLOT_SECONDARY -> config.secondaryAction
            EmailRemoteViewsFactory.ACTION_SLOT_TERTIARY -> config.tertiaryAction
            else -> config.primaryAction
        }
        if (mailAction == MailAction.NONE) return

        executeMailAction(context, appWidgetId, uid, folder, mailAction)
    }

    private fun showToast(context: Context, message: String) {
        android.os.Handler(context.mainLooper).post {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val EXTRA_APP_WIDGET_ID = "appWidgetId"
        const val EXTRA_UID = "uid"
        const val EXTRA_FOLDER = "folder"

        /**
         * @param notifyUi si false (aperçu), le caller notifie la liste après fermeture
         * pour éviter le reset de page launcher pendant le dismiss.
         * @return true si l'action IMAP a réussi
         */
        fun executeMailAction(
            context: Context,
            appWidgetId: Int,
            uid: Long,
            folder: String,
            mailAction: MailAction,
            notifyUi: Boolean = true
        ): Boolean {
            if (mailAction == MailAction.NONE) return false

            val store = SecureStore(context)
            val cache = EmailCache(context)
            val config = store.load(appWidgetId)
            if (!config.isReady()) return false

            return try {
                val client = ImapClient()
                when (mailAction) {
                    MailAction.MOVE -> {
                        require(config.destinationFolder.isNotBlank()) { "Dossier move manquant" }
                        client.move(config, uid, folder, config.destinationFolder.trim())
                    }
                    MailAction.ARCHIVE -> client.archive(config, uid, folder)
                    MailAction.DELETE -> client.delete(config, uid, folder)
                    MailAction.NONE -> Unit
                }
                cache.removeEmail(appWidgetId, uid, folder)
                cache.setError(appWidgetId, null)
                cache.setLoading(appWidgetId, false)
                if (notifyUi) {
                    // Liste seule — pas de rebuild chrome (évite le flash).
                    EmailWidgetProvider.notifyListChanged(context, appWidgetId)
                }
                // Met à jour le cache en silence, sans toucher l'UI.
                ImapSyncWorker.enqueue(context, appWidgetId, silent = true)
                true
            } catch (error: Exception) {
                val message = error.message?.take(120) ?: "Action IMAP échouée"
                cache.setError(appWidgetId, message)
                cache.setLoading(appWidgetId, false)
                // Erreur = chrome (bandeau) : rebuild nécessaire.
                EmailWidgetProvider.refreshWidget(context, appWidgetId)
                android.os.Handler(context.mainLooper).post {
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
                false
            }
        }
    }
}
