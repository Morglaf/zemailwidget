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
import com.zemailwidget.sync.ImapSync
import com.zemailwidget.ui.config.WidgetConfigActivity
import kotlin.concurrent.thread

class EmailWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        // Refresh IMAP uniquement via le bouton manuel (pas de sync auto / batterie).
        appWidgetIds.forEach { appWidgetId ->
            // Le host peut ré-inflater le widget depuis initialLayout sur un
            // ACTION_APPWIDGET_UPDATE : l'adaptateur de collection est alors perdu et la
            // liste reste vide ("aucun mail"). On réapplique donc systématiquement le
            // RemoteViews complet ici pour rattacher la collection. Les mises à jour de
            // données (refresh, suppression) passent par refreshRows(), pas onUpdate, donc
            // aucun rebuild du chrome dans ces flux.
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
                    // Aucun rebuild du chrome ici : le titre ne doit jamais être re-rendu
                    // lors d'un refresh (sinon il clignote sur E-Ink). La sync tourne dans
                    // un thread maintenu en vie par goAsync().
                    val pendingResult = goAsync()
                    val appContext = context.applicationContext
                    thread {
                        try {
                            ImapSync.run(appContext, appWidgetId)
                        } finally {
                            pendingResult.finish()
                        }
                    }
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

        /** Nombre maximum de mails configurables (borne du champ "mails affichés"). */
        const val MAX_ROWS = 10

        private val notifyHandler = Handler(Looper.getMainLooper())
        private val pendingNotifies = mutableMapOf<Int, Runnable>()

        /** Rebuild complet du chrome + (ré)attachement de la collection (config, premier affichage, bandeau erreur). */
        fun refreshWidget(context: Context, appWidgetId: Int) {
            val manager = AppWidgetManager.getInstance(context)
            updateAppWidget(context, manager, appWidgetId)
        }

        /**
         * Rafraîchit UNIQUEMENT le contenu de la liste (widget de collection).
         * [AppWidgetManager.notifyAppWidgetViewDataChanged] ne reconstruit pas le chrome :
         * le titre/pied restent tels quels, donc aucun clignotement. Debounce pour fusionner
         * les appels empilés (action + reprise launcher).
         */
        fun refreshRows(context: Context, appWidgetId: Int) {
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
            val cache = EmailCache(context)
            val status = cache.loadStatus(appWidgetId)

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
                views.setViewVisibility(R.id.widget_footer, View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_list_container, View.VISIBLE)
                views.setViewVisibility(R.id.widget_footer, View.VISIBLE)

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

            // Chrome seulement — la liste est invalidée via refreshRows quand les données changent.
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
