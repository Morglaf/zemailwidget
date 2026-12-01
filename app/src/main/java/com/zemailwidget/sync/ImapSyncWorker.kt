package com.zemailwidget.sync

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.zemailwidget.data.EmailCache
import com.zemailwidget.data.SecureStore
import com.zemailwidget.imap.ImapClient
import com.zemailwidget.widget.EmailWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ImapSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val appWidgetId = inputData.getInt(KEY_APP_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            return@withContext Result.failure()
        }
        val silent = inputData.getBoolean(KEY_SILENT, false)

        val store = SecureStore(applicationContext)
        val cache = EmailCache(applicationContext)
        val config = store.load(appWidgetId)

        if (!config.isReady()) {
            if (!silent) {
                cache.setLoading(appWidgetId, false)
                cache.setError(appWidgetId, "Widget non configuré")
                EmailWidgetProvider.refreshWidget(applicationContext, appWidgetId)
            }
            return@withContext Result.failure()
        }

        // Pas de flash "Chargement…" — on sync puis on met à jour la liste une fois.
        cache.setLoading(appWidgetId, true)

        return@withContext try {
            val emails = ImapClient().listMessages(config)
            cache.saveEmails(appWidgetId, emails)
            cache.setLastSync(appWidgetId, System.currentTimeMillis())
            cache.setError(appWidgetId, null)
            cache.setLoading(appWidgetId, false)

            if (silent) {
                // Cache only — zéro redraw (l'UI a déjà été mise à jour de façon optimiste).
            } else {
                // Refresh manuel : mise à jour des lignes sans rebuild chrome.
                EmailWidgetProvider.refreshRows(applicationContext, appWidgetId)
            }
            Result.success()
        } catch (error: Exception) {
            cache.setLoading(appWidgetId, false)
            if (silent) {
                Result.success()
            } else {
                cache.setError(appWidgetId, error.message?.take(120) ?: "Erreur IMAP")
                EmailWidgetProvider.refreshWidget(applicationContext, appWidgetId)
                Result.retry()
            }
        }
    }

    companion object {
        const val KEY_APP_WIDGET_ID = "appWidgetId"
        const val KEY_SILENT = "silent"
        private const val UNIQUE_PREFIX = "imap_sync_"

        fun enqueue(context: Context, appWidgetId: Int, silent: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<ImapSyncWorker>()
                .setInputData(
                    Data.Builder()
                        .putInt(KEY_APP_WIDGET_ID, appWidgetId)
                        .putBoolean(KEY_SILENT, silent)
                        .build()
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_PREFIX + appWidgetId + if (silent) "_silent" else "",
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun enqueueAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, EmailWidgetProvider::class.java)
            )
            ids.forEach { enqueue(context, it) }
        }
    }
}
