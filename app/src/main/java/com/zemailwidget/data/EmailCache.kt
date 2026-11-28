package com.zemailwidget.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class EmailCache(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("zemail_email_cache", Context.MODE_PRIVATE)

    fun loadEmails(appWidgetId: Int): List<CachedEmail> {
        val raw = prefs.getString(emailsKey(appWidgetId), null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        CachedEmail(
                            uid = obj.getLong("uid"),
                            folder = obj.optString("folder", "INBOX"),
                            subject = obj.optString("subject", "(sans sujet)"),
                            from = obj.optString("from", ""),
                            dateMillis = obj.optLong("date", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveEmails(appWidgetId: Int, emails: List<CachedEmail>) {
        val array = JSONArray()
        emails.forEach { email ->
            array.put(
                JSONObject()
                    .put("uid", email.uid)
                    .put("folder", email.folder)
                    .put("subject", email.subject)
                    .put("from", email.from)
                    .put("date", email.dateMillis)
            )
        }
        prefs.edit().putString(emailsKey(appWidgetId), array.toString()).apply()
    }

    fun removeEmail(appWidgetId: Int, uid: Long, folder: String) {
        val remaining = loadEmails(appWidgetId).filterNot {
            it.uid == uid && it.folder == folder
        }
        saveEmails(appWidgetId, remaining)
    }

    fun loadStatus(appWidgetId: Int): WidgetStatus {
        return WidgetStatus(
            loading = prefs.getBoolean(loadingKey(appWidgetId), false),
            error = prefs.getString(errorKey(appWidgetId), null),
            lastSyncMillis = prefs.getLong(syncKey(appWidgetId), 0L)
        )
    }

    fun setLoading(appWidgetId: Int, loading: Boolean) {
        prefs.edit().putBoolean(loadingKey(appWidgetId), loading).apply()
    }

    fun setError(appWidgetId: Int, error: String?) {
        prefs.edit().putString(errorKey(appWidgetId), error).apply()
    }

    fun setLastSync(appWidgetId: Int, millis: Long) {
        prefs.edit().putLong(syncKey(appWidgetId), millis).apply()
    }

    fun clear(appWidgetId: Int) {
        prefs.edit()
            .remove(emailsKey(appWidgetId))
            .remove(loadingKey(appWidgetId))
            .remove(errorKey(appWidgetId))
            .remove(syncKey(appWidgetId))
            .apply()
    }

    private fun emailsKey(id: Int) = "emails_$id"
    private fun loadingKey(id: Int) = "loading_$id"
    private fun errorKey(id: Int) = "error_$id"
    private fun syncKey(id: Int) = "sync_$id"
}
