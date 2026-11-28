package com.zemailwidget.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray

class SecureStore(context: Context) {

    private val prefs: SharedPreferences

    init {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        prefs = EncryptedSharedPreferences.create(
            context.applicationContext,
            "zemail_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun load(appWidgetId: Int): WidgetConfig {
        val p = "w_$appWidgetId"
        return WidgetConfig(
            host = prefs.getString("${p}_host", "") ?: "",
            port = prefs.getInt("${p}_port", 993),
            security = runCatching {
                ImapSecurity.valueOf(prefs.getString("${p}_security", ImapSecurity.SSL.name)!!)
            }.getOrDefault(ImapSecurity.SSL),
            username = prefs.getString("${p}_username", "") ?: "",
            password = prefs.getString("${p}_password", "") ?: "",
            sourceFolders = loadSourceFolders(p),
            destinationFolder = prefs.getString("${p}_dest", "INBOX") ?: "INBOX",
            archiveFolder = prefs.getString("${p}_archive", "Archive") ?: "Archive",
            maxLines = prefs.getInt("${p}_max_lines", 8).coerceIn(1, 50),
            subjectMaxLines = prefs.getInt("${p}_subject_max_lines", 2).coerceIn(1, 6),
            listTextSizeSp = prefs.getInt("${p}_list_text_sp", 13).coerceIn(10, 20),
            showSender = prefs.getBoolean("${p}_show_sender", true),
            showDate = prefs.getBoolean("${p}_show_date", false),
            showFolderTitle = prefs.getBoolean("${p}_show_title", true),
            showFolderInItem = prefs.getBoolean("${p}_show_folder_item", true),
            textColorArgb = prefs.getInt("${p}_text_color", 0xFF000000.toInt()),
            backgroundColorArgb = prefs.getInt("${p}_bg_color", 0x00000000),
            primaryAction = parseAction(prefs.getString("${p}_primary", MailAction.MOVE.name), MailAction.MOVE),
            secondaryAction = parseAction(prefs.getString("${p}_secondary", MailAction.DELETE.name), MailAction.DELETE),
            tertiaryAction = parseAction(prefs.getString("${p}_tertiary", MailAction.ARCHIVE.name), MailAction.ARCHIVE),
            configured = prefs.getBoolean("${p}_configured", false)
        )
    }

    fun save(appWidgetId: Int, config: WidgetConfig) {
        val p = "w_$appWidgetId"
        val sourcesJson = JSONArray(config.sourceFoldersEffective()).toString()
        prefs.edit()
            .putString("${p}_host", config.host.trim())
            .putInt("${p}_port", config.port)
            .putString("${p}_security", config.security.name)
            .putString("${p}_username", config.username.trim())
            .putString("${p}_password", config.password)
            .putString("${p}_sources", sourcesJson)
            .putString("${p}_source", config.sourceFoldersEffective().firstOrNull() ?: "INBOX")
            .putString("${p}_dest", config.destinationFolder.trim())
            .putString("${p}_archive", config.archiveFolder.trim())
            .putInt("${p}_max_lines", config.maxLines.coerceIn(1, 50))
            .putInt("${p}_subject_max_lines", config.subjectMaxLines.coerceIn(1, 6))
            .putInt("${p}_list_text_sp", config.listTextSizeSp.coerceIn(10, 20))
            .putBoolean("${p}_show_sender", config.showSender)
            .putBoolean("${p}_show_date", config.showDate)
            .putBoolean("${p}_show_title", config.showFolderTitle)
            .putBoolean("${p}_show_folder_item", config.showFolderInItem)
            .putInt("${p}_text_color", config.textColorArgb)
            .putInt("${p}_bg_color", config.backgroundColorArgb)
            .putString("${p}_primary", config.primaryAction.name)
            .putString("${p}_secondary", config.secondaryAction.name)
            .putString("${p}_tertiary", config.tertiaryAction.name)
            .putBoolean("${p}_configured", config.configured)
            .apply()
    }

    fun delete(appWidgetId: Int) {
        val p = "w_$appWidgetId"
        val keys = prefs.all.keys.filter { it.startsWith("${p}_") }
        prefs.edit().also { editor ->
            keys.forEach { editor.remove(it) }
        }.apply()
    }

    private fun loadSourceFolders(prefix: String): List<String> {
        val raw = prefs.getString("${prefix}_sources", null)
        if (!raw.isNullOrBlank()) {
            val parsed = runCatching {
                val array = JSONArray(raw)
                buildList {
                    for (i in 0 until array.length()) {
                        val name = array.optString(i, "").trim()
                        if (name.isNotBlank()) add(name)
                    }
                }
            }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) return parsed.distinct()
        }
        val legacy = prefs.getString("${prefix}_source", "INBOX")?.trim().orEmpty()
        return listOf(legacy.ifBlank { "INBOX" })
    }

    private fun parseAction(raw: String?, fallback: MailAction): MailAction {
        return runCatching { MailAction.valueOf(raw!!) }.getOrDefault(fallback)
    }
}
