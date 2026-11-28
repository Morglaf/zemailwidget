package com.zemailwidget.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.zemailwidget.R
import com.zemailwidget.data.CachedEmail
import com.zemailwidget.data.EmailCache
import com.zemailwidget.data.MailAction
import com.zemailwidget.data.SecureStore
import com.zemailwidget.data.WidgetConfig
import java.util.Date

class EmailRemoteViewsFactory(
    private val context: Context,
    intent: Intent
) : RemoteViewsService.RemoteViewsFactory {

    private val appWidgetId = intent.getIntExtra(
        AppWidgetManager.EXTRA_APPWIDGET_ID,
        AppWidgetManager.INVALID_APPWIDGET_ID
    )

    private val store = SecureStore(context)
    private val cache = EmailCache(context)

    private var emails: List<CachedEmail> = emptyList()
    private var config: WidgetConfig = WidgetConfig()

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        config = store.load(appWidgetId)
        emails = cache.loadEmails(appWidgetId).take(config.maxLines)
    }

    override fun onDestroy() {
        emails = emptyList()
    }

    override fun getCount(): Int = emails.size

    override fun getViewAt(position: Int): RemoteViews {
        val email = emails.getOrNull(position) ?: return RemoteViews(context.packageName, R.layout.widget_email_item)
        val views = RemoteViews(context.packageName, R.layout.widget_email_item)

        val textSp = config.listTextSizeSp.coerceIn(10, 20).toFloat()
        views.setTextViewText(R.id.item_subject, email.subject)
        views.setInt(R.id.item_subject, "setMaxLines", config.subjectMaxLines.coerceIn(1, 6))
        views.setTextViewTextSize(R.id.item_subject, TypedValue.COMPLEX_UNIT_SP, textSp)
        views.setTextViewTextSize(R.id.item_meta, TypedValue.COMPLEX_UNIT_SP, (textSp - 2f).coerceAtLeast(8f))
        views.setTextViewTextSize(R.id.item_primary_action, TypedValue.COMPLEX_UNIT_SP, textSp + 4f)
        views.setTextViewTextSize(R.id.item_secondary_action, TypedValue.COMPLEX_UNIT_SP, textSp + 4f)
        views.setTextViewTextSize(R.id.item_tertiary_action, TypedValue.COMPLEX_UNIT_SP, textSp + 4f)
        views.setTextColor(R.id.item_subject, config.textColorArgb)
        views.setTextColor(R.id.item_meta, dimColor(config.textColorArgb))
        views.setTextColor(R.id.item_primary_action, config.textColorArgb)
        views.setTextColor(R.id.item_secondary_action, config.textColorArgb)
        views.setTextColor(R.id.item_tertiary_action, config.textColorArgb)

        val meta = buildMeta(email, config)
        if (meta.isBlank()) {
            views.setViewVisibility(R.id.item_meta, View.GONE)
        } else {
            views.setViewVisibility(R.id.item_meta, View.VISIBLE)
            views.setTextViewText(R.id.item_meta, meta)
        }

        // Clic texte = aperçu (pas l'action primaire)
        val previewFill = fillIntent(email, ACTION_SLOT_PREVIEW)
        views.setOnClickFillInIntent(R.id.item_text_block, previewFill)
        views.setOnClickFillInIntent(R.id.item_subject, previewFill)
        views.setOnClickFillInIntent(R.id.item_meta, previewFill)

        bindActionButton(
            views,
            R.id.item_primary_action,
            config.primaryAction,
            fillIntent(email, ACTION_SLOT_PRIMARY)
        )
        bindActionButton(
            views,
            R.id.item_secondary_action,
            config.secondaryAction,
            fillIntent(email, ACTION_SLOT_SECONDARY)
        )
        bindActionButton(
            views,
            R.id.item_tertiary_action,
            config.tertiaryAction,
            fillIntent(email, ACTION_SLOT_TERTIARY)
        )

        return views
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long {
        val email = emails.getOrNull(position) ?: return position.toLong()
        return (email.folder.hashCode().toLong() shl 32) xor (email.uid and 0xffffffffL)
    }

    override fun hasStableIds(): Boolean = true

    private fun fillIntent(email: CachedEmail, actionSlot: Int): Intent {
        return Intent().apply {
            putExtra(EmailActionReceiver.EXTRA_APP_WIDGET_ID, appWidgetId)
            putExtra(EmailActionReceiver.EXTRA_UID, email.uid)
            putExtra(EmailActionReceiver.EXTRA_FOLDER, email.folder)
            putExtra(EXTRA_ACTION_SLOT, actionSlot)
        }
    }

    private fun bindActionButton(
        views: RemoteViews,
        viewId: Int,
        action: MailAction,
        fill: Intent
    ) {
        if (action == MailAction.NONE) {
            views.setViewVisibility(viewId, View.GONE)
            return
        }
        views.setViewVisibility(viewId, View.VISIBLE)
        views.setTextViewText(viewId, labelFor(action))
        views.setOnClickFillInIntent(viewId, fill)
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

    private fun labelFor(action: MailAction): String {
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

    companion object {
        const val EXTRA_ACTION_SLOT = "actionSlot"
        const val ACTION_SLOT_PREVIEW = -1
        const val ACTION_SLOT_PRIMARY = 0
        const val ACTION_SLOT_SECONDARY = 1
        const val ACTION_SLOT_TERTIARY = 2

        /** @deprecated kept for old PendingIntent extras */
        const val EXTRA_IS_SECONDARY = "isSecondary"
    }
}
