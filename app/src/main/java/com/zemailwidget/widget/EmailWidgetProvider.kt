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
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.zemailwidget.R
import com.zemailwidget.data.EmailCache
import com.zemailwidget.data.SecureStore
import com.zemailwidget.sync.ImapSyncWorker
import com.zemailwidget.ui.config.WidgetConfigActivity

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

        private val notifyHandler = Handler(Looper.getMainLooper())
        private val pendingNotifies = mutableMapOf<Int, Runnable>()

        /** Rebuild chrome (config, premier affichage, bandeau erreur). Pas de reload liste. */
        fun refreshWidget(context: Context, appWidgetId: Int) {
            val manager = AppWidgetManager.getInstance(context)
            updateAppWidget(context, manager, appWidgetId)
        }

        /**
         * Mise à jour liste seule — évite le flash d'un rebuild RemoteViews complet.
         * Debounce pour fusionner les appels empilés (action + reprise launcher).
         */
        fun notifyListChanged(context: Context, appWidgetId: Int) {
            val appContext = context.applicationContext
            synchronized(pendingNotifies) {
                pendingNotifies.remove(appWidgetId)?.let { notifyHandler.removeCallbacks(it) }
                val runnable = Runnable {
                    synchronized(pendingNotifies) { pendingNotifies.remove(appWidgetId) }
                    AppWidgetManager.getInstance(appContext)
                        .notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_list)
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

                val serviceIntent = Intent(context, EmailRemoteViewsService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
                }
                views.setRemoteAdapter(R.id.widget_list, serviceIntent)
                views.setEmptyView(R.id.widget_list, R.id.widget_empty)
                views.setTextColor(R.id.widget_empty, dimColor(config.textColorArgb))

                val clickTemplate = Intent(context, EmailActionReceiver::class.java).apply {
                    action = ACTION_ITEM_CLICK
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    data = Uri.parse("zemail://item/$appWidgetId")
                }
                val clickPending = PendingIntent.getBroadcast(
                    context,
                    appWidgetId * 1000 + 7,
                    clickTemplate,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                views.setPendingIntentTemplate(R.id.widget_list, clickPending)
            }

            // Chrome seulement — la liste est invalidée via notifyListChanged quand les données changent.
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun dimColor(color: Int): Int {
            val alpha = (color ushr 24) and 0xFF
            val rgb = color and 0x00FFFFFF
            val dimAlpha = (alpha * 0.65f).toInt().coerceIn(0, 255)
            return (dimAlpha shl 24) or rgb
        }
    }
}
