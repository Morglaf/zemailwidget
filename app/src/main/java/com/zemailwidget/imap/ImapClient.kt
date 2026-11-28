package com.zemailwidget.imap

import com.zemailwidget.data.CachedEmail
import com.zemailwidget.data.EmailPreview
import com.zemailwidget.data.ImapSecurity
import com.zemailwidget.data.WidgetConfig
import java.util.Properties
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.Store
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress

class ImapClient {

    fun listFolders(config: WidgetConfig): List<String> {
        return withStore(config) { store ->
            store.defaultFolder.list("*")
                .map { it.fullName.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
        }
    }

    fun listMessages(config: WidgetConfig): List<CachedEmail> {
        val folders = config.sourceFoldersEffective()
        require(folders.isNotEmpty()) { "Aucun dossier source" }

        return withStore(config) { store ->
            val all = folders.flatMap { folderName ->
                listFromFolder(store, folderName, config.maxLines)
            }
            all
                .sortedByDescending { it.dateMillis }
                .take(config.maxLines)
        }
    }

    fun move(config: WidgetConfig, uid: Long, fromFolder: String, toFolder: String) {
        require(toFolder.isNotBlank()) { "Dossier destination manquant" }
        require(fromFolder.isNotBlank()) { "Dossier source manquant" }
        withStore(config) { store ->
            moveMessage(store, uid, fromFolder, toFolder)
        }
    }

    fun archive(config: WidgetConfig, uid: Long, fromFolder: String) {
        require(config.archiveFolder.isNotBlank()) { "Dossier archive manquant" }
        move(config, uid, fromFolder, config.archiveFolder.trim())
    }

    fun delete(config: WidgetConfig, uid: Long, fromFolder: String) {
        require(fromFolder.isNotBlank()) { "Dossier source manquant" }
        withStore(config) { store ->
            val folder = openFolder(store, fromFolder, Folder.READ_WRITE)
            try {
                val uidFolder = folder as UIDFolder
                val message = uidFolder.getMessageByUID(uid)
                    ?: error("Message introuvable (uid=$uid, folder=$fromFolder)")
                message.setFlag(Flags.Flag.DELETED, true)
                folder.expunge()
            } finally {
                if (folder.isOpen) folder.close(true)
            }
        }
    }

    fun fetchPreview(
        config: WidgetConfig,
        uid: Long,
        fromFolder: String,
        maxChars: Int = 800
    ): EmailPreview {
        require(fromFolder.isNotBlank()) { "Dossier source manquant" }
        return withStore(config) { store ->
            val folder = openFolder(store, fromFolder, Folder.READ_ONLY)
            try {
                val uidFolder = folder as UIDFolder
                val message = uidFolder.getMessageByUID(uid)
                    ?: error("Message introuvable (uid=$uid, folder=$fromFolder)")
                val from = message.from
                    ?.firstOrNull()
                    ?.let { address ->
                        val internet = address as? InternetAddress
                        internet?.personal?.takeIf { it.isNotBlank() }
                            ?: internet?.address
                            ?: address.toString()
                    }
                    ?: ""
                val body = extractText(message)
                    .replace("\r\n", "\n")
                    .trim()
                    .ifBlank { "(pas de contenu texte)" }
                EmailPreview(
                    uid = uid,
                    folder = fromFolder,
                    subject = message.subject?.takeIf { it.isNotBlank() } ?: "(sans sujet)",
                    from = from,
                    dateMillis = message.receivedDate?.time
                        ?: message.sentDate?.time
                        ?: 0L,
                    bodyPreview = body.take(maxChars)
                )
            } finally {
                folder.close(false)
            }
        }
    }

    private fun extractText(part: Part): String {
        return try {
            when {
                part.isMimeType("text/plain") -> {
                    (part.content as? String).orEmpty()
                }
                part.isMimeType("text/html") -> {
                    stripHtml((part.content as? String).orEmpty())
                }
                part.isMimeType("multipart/alternative") -> {
                    val multipart = part.content as Multipart
                    var plain = ""
                    var html = ""
                    for (i in 0 until multipart.count) {
                        val child = multipart.getBodyPart(i)
                        when {
                            child.isMimeType("text/plain") && plain.isBlank() ->
                                plain = extractText(child)
                            child.isMimeType("text/html") && html.isBlank() ->
                                html = extractText(child)
                            child.isMimeType("multipart/*") -> {
                                val nested = extractText(child)
                                if (plain.isBlank()) plain = nested
                            }
                        }
                    }
                    plain.ifBlank { html }
                }
                part.isMimeType("multipart/*") -> {
                    val multipart = part.content as Multipart
                    buildString {
                        for (i in 0 until multipart.count) {
                            val child = multipart.getBodyPart(i)
                            if (child.disposition.equals(Part.ATTACHMENT, ignoreCase = true)) {
                                continue
                            }
                            val text = extractText(child)
                            if (text.isNotBlank()) {
                                if (isNotEmpty()) append("\n")
                                append(text)
                                break
                            }
                        }
                    }
                }
                else -> ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun stripHtml(html: String): String {
        return html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p>"), "\n")
            .replace(Regex("(?i)</div>"), "\n")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("&nbsp;"), " ")
            .replace(Regex("&amp;"), "&")
            .replace(Regex("&lt;"), "<")
            .replace(Regex("&gt;"), ">")
            .replace(Regex("&quot;"), "\"")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private fun listFromFolder(store: Store, folderName: String, limit: Int): List<CachedEmail> {
        val folder = openFolder(store, folderName, Folder.READ_ONLY)
        try {
            val uidFolder = folder as UIDFolder
            val messages = folder.messages
            val start = (messages.size - limit).coerceAtLeast(0)
            return messages
                .slice(start until messages.size)
                .reversed()
                .map { message ->
                    val from = message.from
                        ?.firstOrNull()
                        ?.let { address ->
                            val internet = address as? InternetAddress
                            internet?.personal?.takeIf { it.isNotBlank() }
                                ?: internet?.address
                                ?: address.toString()
                        }
                        ?: ""
                    CachedEmail(
                        uid = uidFolder.getUID(message),
                        folder = folderName,
                        subject = message.subject?.takeIf { it.isNotBlank() } ?: "(sans sujet)",
                        from = from,
                        dateMillis = message.receivedDate?.time
                            ?: message.sentDate?.time
                            ?: 0L
                    )
                }
        } finally {
            folder.close(false)
        }
    }

    private fun moveMessage(store: Store, uid: Long, fromFolder: String, toFolder: String) {
        val source = openFolder(store, fromFolder, Folder.READ_WRITE)
        try {
            val uidFolder = source as UIDFolder
            val message = uidFolder.getMessageByUID(uid)
                ?: error("Message introuvable (uid=$uid, folder=$fromFolder)")
            val destination = openFolder(store, toFolder, Folder.READ_WRITE)
            try {
                source.copyMessages(arrayOf(message), destination)
                message.setFlag(Flags.Flag.DELETED, true)
                source.expunge()
            } finally {
                if (destination.isOpen) destination.close(false)
            }
        } finally {
            if (source.isOpen) source.close(true)
        }
    }

    private fun <T> withStore(config: WidgetConfig, block: (Store) -> T): T {
        val session = Session.getInstance(buildProperties(config))
        val protocol = if (config.security == ImapSecurity.SSL) "imaps" else "imap"
        val store = session.getStore(protocol)
        store.connect(config.host, config.port, config.username, config.password)
        try {
            return block(store)
        } finally {
            if (store.isConnected) store.close()
        }
    }

    private fun openFolder(store: Store, name: String, mode: Int): Folder {
        val folder = store.getFolder(name)
        if (!folder.exists()) {
            error("Dossier introuvable: $name")
        }
        folder.open(mode)
        return folder
    }

    private fun buildProperties(config: WidgetConfig): Properties {
        val props = Properties()
        when (config.security) {
            ImapSecurity.SSL -> {
                props["mail.store.protocol"] = "imaps"
                props["mail.imaps.host"] = config.host
                props["mail.imaps.port"] = config.port.toString()
                props["mail.imaps.ssl.enable"] = "true"
                props["mail.imaps.ssl.trust"] = "*"
                props["mail.imaps.ssl.checkserveridentity"] = "false"
            }
            ImapSecurity.STARTTLS -> {
                props["mail.store.protocol"] = "imap"
                props["mail.imap.host"] = config.host
                props["mail.imap.port"] = config.port.toString()
                props["mail.imap.starttls.enable"] = "true"
                props["mail.imap.starttls.required"] = "true"
                props["mail.imap.ssl.trust"] = "*"
                props["mail.imap.ssl.checkserveridentity"] = "false"
            }
        }
        props["mail.imap.connectiontimeout"] = "15000"
        props["mail.imap.timeout"] = "20000"
        props["mail.imaps.connectiontimeout"] = "15000"
        props["mail.imaps.timeout"] = "20000"
        return props
    }
}
