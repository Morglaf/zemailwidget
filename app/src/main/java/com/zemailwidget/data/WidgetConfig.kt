package com.zemailwidget.data

enum class MailAction {
    MOVE,
    ARCHIVE,
    DELETE,
    NONE
}

enum class ImapSecurity {
    SSL,
    STARTTLS
}

data class WidgetConfig(
    val host: String = "",
    val port: Int = 993,
    val security: ImapSecurity = ImapSecurity.SSL,
    val username: String = "",
    val password: String = "",
    val sourceFolders: List<String> = listOf("INBOX"),
    val destinationFolder: String = "INBOX",
    val archiveFolder: String = "Archive",
    val maxLines: Int = 8,
    val subjectMaxLines: Int = 2,
    /** Taille de police liste (sp), plage 10–20. */
    val listTextSizeSp: Int = 13,
    val showSender: Boolean = true,
    val showDate: Boolean = false,
    val showFolderTitle: Boolean = true,
    val showFolderInItem: Boolean = true,
    val textColorArgb: Int = 0xFF000000.toInt(),
    val backgroundColorArgb: Int = 0x00000000,
    val primaryAction: MailAction = MailAction.MOVE,
    val secondaryAction: MailAction = MailAction.DELETE,
    val tertiaryAction: MailAction = MailAction.ARCHIVE,
    val configured: Boolean = false
) {
    fun sourceFoldersEffective(): List<String> {
        return sourceFolders
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
    }

    fun titleLabel(): String {
        val folders = sourceFoldersEffective()
        return when {
            folders.isEmpty() -> ""
            folders.size == 1 -> folders.first()
            else -> folders.joinToString(" · ")
        }
    }

    fun isReady(): Boolean {
        return configured &&
            host.isNotBlank() &&
            username.isNotBlank() &&
            password.isNotBlank() &&
            sourceFoldersEffective().isNotEmpty()
    }
}

data class CachedEmail(
    val uid: Long,
    val folder: String,
    val subject: String,
    val from: String,
    val dateMillis: Long
)

data class EmailPreview(
    val uid: Long,
    val folder: String,
    val subject: String,
    val from: String,
    val dateMillis: Long,
    val bodyPreview: String
)

data class WidgetStatus(
    val loading: Boolean = false,
    val error: String? = null,
    val lastSyncMillis: Long = 0L
)
