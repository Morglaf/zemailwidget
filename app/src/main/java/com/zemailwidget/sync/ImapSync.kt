package com.zemailwidget.sync

import android.appwidget.AppWidgetManager
import android.content.Context
import com.zemailwidget.data.EmailCache
import com.zemailwidget.data.SecureStore
import com.zemailwidget.imap.ImapClient
import com.zemailwidget.widget.EmailWidgetProvider

/**
 * Synchronisation IMAP exécutée hors WorkManager.
 *
 * WorkManager active/désactive son `RescheduleReceiver` à chaque job, ce qui émet un
 * `ACTION_PACKAGE_CHANGED` pour notre package ; le système relaie alors un
 * `ACTION_APPWIDGET_UPDATE` au widget → `onUpdate` → rebuild complet (titre + liste)
 * → clignotement. On exécute donc la sync directement dans un thread d'arrière-plan,
 * comme le fait déjà [com.zemailwidget.widget.EmailActionReceiver].
 */
object ImapSync {

    /** Bloquant : à appeler depuis un thread d'arrière-plan. */
    fun run(context: Context, appWidgetId: Int, silent: Boolean = false) {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return

        val store = SecureStore(context)
        val cache = EmailCache(context)
        val config = store.load(appWidgetId)

        if (!config.isReady()) {
            if (!silent) {
                cache.setLoading(appWidgetId, false)
                cache.setError(appWidgetId, "Widget non configuré")
                EmailWidgetProvider.refreshWidget(context, appWidgetId)
            }
            return
        }

        // Pas de flash "Chargement…" — on sync puis on met à jour la liste une fois.
        cache.setLoading(appWidgetId, true)

        try {
            val emails = ImapClient().listMessages(config)
            val previous = cache.loadEmails(appWidgetId)
            cache.saveEmails(appWidgetId, emails)
            cache.setLastSync(appWidgetId, System.currentTimeMillis())
            cache.setError(appWidgetId, null)
            cache.setLoading(appWidgetId, false)

            when {
                silent -> {
                    // Cache only — zéro redraw (l'UI a déjà été mise à jour de façon optimiste).
                }
                emails != previous -> {
                    // Refresh manuel : mise à jour des lignes sans rebuild chrome.
                    EmailWidgetProvider.refreshRows(context, appWidgetId)
                }
                else -> {
                    // Rien n'a changé : on ne redessine rien (évite le clignotement E-Ink).
                }
            }
        } catch (error: Exception) {
            cache.setLoading(appWidgetId, false)
            if (!silent) {
                cache.setError(appWidgetId, error.message?.take(120) ?: "Erreur IMAP")
                EmailWidgetProvider.refreshWidget(context, appWidgetId)
            }
        }
    }
}
