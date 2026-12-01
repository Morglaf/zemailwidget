package com.zemailwidget.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.zemailwidget.R
import com.zemailwidget.data.CachedEmail
import com.zemailwidget.data.EmailCache
import com.zemailwidget.data.MailAction
import com.zemailwidget.data.SecureStore
import com.zemailwidget.data.WidgetConfig
import com.zemailwidget.sync.ImapSyncWorker
import com.zemailwidget.ui.config.WidgetConfigActivity
import java.util.Date

class EmailWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        // Refresh IMAP uniquement via le bouton manuel (pas de sync auto / batterie).
        appWidgetIds.forEach { appWidgetId ->
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH -> {
                val appWidgetId = intent.getIntExtra(
                    AppWidgetManager.EXTRA_APPWIDGET_ID,
                    AppWidgetManager.INVALID_APPWIDGET_ID
                )
                if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    ImapSyncWorker.enqueue(context, appWidgetId)
                }
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val store = SecureStore(context)
        val cache = EmailCache(context)
        appWidgetIds.forEach { id ->
            store.delete(id)
            cache.clear(id)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.zemailwidget.action.REFRESH"
        private const val ACTION_ITEM_CLICK = "com.zemailwidget.action.ITEM_CLICK"
        private const val NOTIFY_DEBOUNCE_MS = 250L

        /** Nombre de lignes fixes déclarées dans widget_email.xml. */
        const val MAX_ROWS = 10

        private val ROW_IDS = intArrayOf(
            R.id.item_row_0, R.id.item_row_1, R.id.item_row_2, R.id.item_row_3,
            R.id.item_row_4, R.id.item_row_5, R.id.item_row_6, R.id.item_row_7,
            R.id.item_row_8, R.id.item_row_9
        )
        private val SUBJECT_IDS = intArrayOf(
            R.id.item_subject_0, R.id.item_subject_1, R.id.item_subject_2, R.id.item_subject_3,
            R.id.item_subject_4, R.id.item_subject_5, R.id.item_subject_6, R.id.item_subject_7,
            R.id.item_subject_8, R.id.item_subject_9
        )
        private val META_IDS = intArrayOf(
            R.id.item_meta_0, R.id.item_meta_1, R.id.item_meta_2, R.id.item_meta_3,
            R.id.item_meta_4, R.id.item_meta_5, R.id.item_meta_6, R.id.item_meta_7,
            R.id.item_meta_8, R.id.item_meta_9
        )
        private val PRIMARY_IDS = intArrayOf(
            R.id.item_primary_0, R.id.item_primary_1, R.id.item_primary_2, R.id.item_primary_3,
            R.id.item_primary_4, R.id.item_primary_5, R.id.item_primary_6, R.id.item_primary_7,
            R.id.item_primary_8, R.id.item_primary_9
        )
        private val SECONDARY_IDS = intArrayOf(
            R.id.item_secondary_0, R.id.item_secondary_1, R.id.item_secondary_2, R.id.item_secondary_3,
            R.id.item_secondary_4, R.id.item_secondary_5, R.id.item_secondary_6, R.id.item_secondary_7,
            R.id.item_secondary_8, R.id.item_secondary_9
        )
        private val TERTIARY_IDS = intArrayOf(
            R.id.item_tertiary_0, R.id.item_tertiary_1, R.id.item_tertiary_2, R.id.item_tertiary_3,
            R.id.item_tertiary_4, R.id.item_tertiary_5, R.id.item_tertiary_6, R.id.item_tertiary_7,
            R.id.item_tertiary_8, R.id.item_tertiary_9
        )

        private val notifyHandler = Handler(Looper.getMainLooper())
        private val pendingNotifies = mutableMapOf<Int, Runnable>()

        /** Rebuild chrome (config, premier affichage, bandeau erreur) + lignes. */
        fun refreshWidget(context: Context, appWidgetId: Int) {
            val manager = AppWidgetManager.getInstance(context)
            updateAppWidget(context, manager, appWidgetId)
        }

        /**
         * Mise à jour des lignes SEULE via partiallyUpdateAppWidget — aucun rebuild du chrome,
         * aucune invalidation de collection : pas de clignotement, le reste reste en place.
         * Debounce pour fusionner les appels empilés (action + reprise launcher).
         */
        fun refreshRows(context: Context, appWidgetId: Int) {
            val appContext = context.applicationContext
            synchronized(pendingNotifies) {
                pendingNotifies.remove(appWidgetId)?.let { notifyHandler.removeCallbacks(it) }
                val runnable = Runnable {
                    synchronized(pendingNotifies) { pendingNotifies.remove(appWidgetId) }
                    val config = SecureStore(appContext).load(appWidgetId)
                    val emails = EmailCache(appContext).loadEmails(appWidgetId)
                    val partial = RemoteViews(appContext.packageName, R.layout.widget_email)
                    bindRows(appContext, partial, appWidgetId, config, emails)
                    AppWidgetManager.getInstance(appContext)
                        .partiallyUpdateAppWidget(appWidgetId, partial)
                }
                pendingNotifies[appWidgetId] = runnable
                notifyHandler.postDelayed(runnable, NOTIFY_DEBOUNCE_MS)
            }
        }

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, EmailWidgetProvider::class.java)
            )
            ids.forEach { refreshWidget(context, it) }
        }

        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val config = SecureStore(context).load(appWidgetId)
            val status = EmailCache(context).loadStatus(appWidgetId)
            val views = RemoteViews(context.packageName, R.layout.widget_email)
            val textSp = config.listTextSizeSp.coerceIn(10, 20).toFloat()

            views.setInt(R.id.widget_root, "setBackgroundColor", config.backgroundColorArgb)
            views.setTextViewTextSize(
                R.id.widget_title,
                TypedValue.COMPLEX_UNIT_SP,
                (textSp - 1f).coerceAtLeast(10f)
            )
            views.setTextViewTextSize(
                R.id.widget_status,
                TypedValue.COMPLEX_UNIT_SP,
                (textSp - 2f).coerceAtLeast(9f)
            )
            views.setTextColor(R.id.widget_title, config.textColorArgb)
            views.setTextColor(R.id.widget_status, dimColor(config.textColorArgb))
            views.setInt(R.id.widget_refresh, "setColorFilter", config.textColorArgb)

            if (config.showFolderTitle && config.isReady()) {
                views.setViewVisibility(R.id.widget_title, View.VISIBLE)
                views.setTextViewText(R.id.widget_title, config.titleLabel())
            } else if (!config.isReady()) {
                views.setViewVisibility(R.id.widget_title, View.VISIBLE)
                views.setTextViewText(R.id.widget_title, context.getString(R.string.not_configured))
            } else {
                views.setViewVisibility(R.id.widget_title, View.GONE)
            }

            // Pas de "Chargement…" : ça décale la liste et flash. Erreurs seulement.
            val statusText = when {
                !status.error.isNullOrBlank() -> status.error
                else -> null
            }
            if (statusText.isNullOrBlank()) {
                views.setViewVisibility(R.id.widget_status, View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_status, View.VISIBLE)
                views.setTextViewText(R.id.widget_status, statusText)
            }

            val refreshIntent = Intent(context, EmailWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse("zemail://refresh/$appWidgetId")
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                appWidgetId,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_refresh, refreshPending)

            if (!config.isReady()) {
                val configIntent = Intent(context, WidgetConfigActivity::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    data = Uri.parse("zemail://config/$appWidgetId")
                }
                val configPending = PendingIntent.getActivity(
                    context,
                    appWidgetId,
                    configIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_title, configPending)
                views.setViewVisibility(R.id.widget_list_container, View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_list_container, View.VISIBLE)
                val emails = EmailCache(context).loadEmails(appWidgetId)
                bindRows(context, views, appWidgetId, config, emails)
            }

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        /**
         * Renseigne les [MAX_ROWS] lignes fixes : texte, tailles, couleurs, visibilité et clics.
         * N'agit QUE sur les vues de lignes → utilisable en update partiel (aucun relayout global).
         */
        private fun bindRows(
            context: Context,
            views: RemoteViews,
            appWidgetId: Int,
            config: WidgetConfig,
            emails: List<CachedEmail>
        ) {
            val textSp = config.listTextSizeSp.coerceIn(10, 20).toFloat()
            val rows = emails.take(minOf(config.maxLines.coerceAtLeast(1), MAX_ROWS))

            for (i in 0 until MAX_ROWS) {
                val email = rows.getOrNull(i)
                if (email == null) {
                    views.setViewVisibility(ROW_IDS[i], View.GONE)
                    continue
                }
                views.setViewVisibility(ROW_IDS[i], View.VISIBLE)

                views.setTextViewText(SUBJECT_IDS[i], email.subject)
                views.setInt(SUBJECT_IDS[i], "setMaxLines", config.subjectMaxLines.coerceIn(1, 6))
                views.setTextViewTextSize(SUBJECT_IDS[i], TypedValue.COMPLEX_UNIT_SP, textSp)
                views.setTextViewTextSize(META_IDS[i], TypedValue.COMPLEX_UNIT_SP, (textSp - 2f).coerceAtLeast(8f))
                views.setTextColor(SUBJECT_IDS[i], config.textColorArgb)
                views.setTextColor(META_IDS[i], dimColor(config.textColorArgb))

                val meta = buildMeta(email, config)
                if (meta.isBlank()) {
                    views.setViewVisibility(META_IDS[i], View.GONE)
                } else {
                    views.setViewVisibility(META_IDS[i], View.VISIBLE)
                    views.setTextViewText(META_IDS[i], meta)
                }

                // Clic ligne = aperçu
                views.setOnClickPendingIntent(
                    ROW_IDS[i],
                    rowPending(context, appWidgetId, i, EmailActionReceiver.ACTION_SLOT_PREVIEW, email)
                )

                bindActionButton(
                    context, views, PRIMARY_IDS[i], config.primaryAction, appWidgetId, i,
                    EmailActionReceiver.ACTION_SLOT_PRIMARY, config, email, textSp
                )
                bindActionButton(
                    context, views, SECONDARY_IDS[i], config.secondaryAction, appWidgetId, i,
                    EmailActionReceiver.ACTION_SLOT_SECONDARY, config, email, textSp
                )
                bindActionButton(
                    context, views, TERTIARY_IDS[i], config.tertiaryAction, appWidgetId, i,
                    EmailActionReceiver.ACTION_SLOT_TERTIARY, config, email, textSp
                )
            }

            views.setViewVisibility(
                R.id.widget_empty,
                if (rows.isEmpty()) View.VISIBLE else View.GONE
            )
        }

        private fun bindActionButton(
            context: Context,
            views: RemoteViews,
            viewId: Int,
            action: MailAction,
            appWidgetId: Int,
            index: Int,
            slot: Int,
            config: WidgetConfig,
            email: CachedEmail,
            textSp: Float
        ) {
            if (action == MailAction.NONE) {
                views.setViewVisibility(viewId, View.GONE)
                return
            }
            views.setViewVisibility(viewId, View.VISIBLE)
            views.setTextViewText(viewId, labelFor(context, action))
            views.setTextColor(viewId, config.textColorArgb)
            views.setTextViewTextSize(viewId, TypedValue.COMPLEX_UNIT_SP, textSp + 4f)
            views.setOnClickPendingIntent(
                viewId,
                rowPending(context, appWidgetId, index, slot, email)
            )
        }

        private fun rowPending(
            context: Context,
            appWidgetId: Int,
            index: Int,
            slot: Int,
            email: CachedEmail
        ): PendingIntent {
            val intent = Intent(context, EmailActionReceiver::class.java).apply {
                action = ACTION_ITEM_CLICK
                putExtra(EmailActionReceiver.EXTRA_APP_WIDGET_ID, appWidgetId)
                putExtra(EmailActionReceiver.EXTRA_UID, email.uid)
                putExtra(EmailActionReceiver.EXTRA_FOLDER, email.folder)
                putExtra(EmailActionReceiver.EXTRA_ACTION_SLOT, slot)
                data = Uri.parse("zemail://item/$appWidgetId/$index/$slot")
            }
            val requestCode = appWidgetId * 1000 + index * 10 + (slot + 1)
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildMeta(email: CachedEmail, config: WidgetConfig): String {
            val parts = mutableListOf<String>()
            val multiFolder = config.sourceFoldersEffective().size > 1
            if (config.showFolderInItem && (multiFolder || config.showFolderTitle) && email.folder.isNotBlank()) {
                parts += email.folder
            }
            if (config.showSender && email.from.isNotBlank()) {
                parts += email.from
            }
            if (config.showDate && email.dateMillis > 0L) {
                parts += DateFormat.format("dd/MM HH:mm", Date(email.dateMillis)).toString()
            }
            return parts.joinToString(" · ")
        }

        private fun labelFor(context: Context, action: MailAction): String {
            return when (action) {
                MailAction.MOVE -> context.getString(R.string.action_move)
                MailAction.ARCHIVE -> context.getString(R.string.action_archive)
                MailAction.DELETE -> context.getString(R.string.action_delete)
                MailAction.NONE -> ""
            }
        }

        private fun dimColor(color: Int): Int {
            val alpha = (color ushr 24) and 0xFF
            val rgb = color and 0x00FFFFFF
            val dimAlpha = (alpha * 0.65f).toInt().coerceIn(0, 255)
            return (dimAlpha shl 24) or rgb
        }
    }
}
