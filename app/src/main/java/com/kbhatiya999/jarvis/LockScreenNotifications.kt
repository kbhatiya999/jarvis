package com.kbhatiya999.jarvis

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import com.kbhatiya999.jarvis.domain.PrivacyPolicy

/**
 * T14: Applies [PrivacyPolicy.lockScreenPreview] uniformly to Android notifications so private,
 * money, health, or family items show only "Important reminder" on the lock screen and remain
 * distinguishable from ordinary reminders at a glance.
 */
internal object LockScreenNotifications {
    fun apply(
        context: Context,
        builder: NotificationCompat.Builder,
        channelId: String,
        sensitive: Boolean,
        ordinaryTitle: String = PrivacyPolicy.LOCK_ORDINARY_TITLE,
        ordinaryText: String = PrivacyPolicy.LOCK_ORDINARY_TEXT,
        actions: List<NotificationCompat.Action> = emptyList(),
    ): NotificationCompat.Builder {
        val preview = PrivacyPolicy.lockScreenPreview(
            sensitive = sensitive,
            ordinaryTitle = ordinaryTitle,
            ordinaryText = ordinaryText,
        )
        actions.forEach { builder.addAction(it) }
        builder
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            // 145/39.5 (row 75): a locked phone cannot finish a private item
            .setPublicVersion(buildPublic(context, channelId, preview, if (preview.sensitive) actions.filterNot { it.title == "Done" } else actions))
        if (preview.sensitive) {
            builder.setPriority(NotificationCompat.PRIORITY_HIGH)
        }
        return builder
    }

    /** Looks up an item's visibility in the local catalogue / working set, falling back to text check. */
    fun isItemSensitive(context: Context, aboutId: String?, vararg texts: String): Boolean {
        val visibility = if (!aboutId.isNullOrBlank()) {
            runCatching {
                val memory = AndroidPlatform.jarvis(context).memory
                memory.livingCatalogue().firstOrNull { it.id == aboutId }?.visibility
                    ?: memory.currentWorkingSet()?.let { ws ->
                        ws.intentions.firstOrNull { it.aboutId == aboutId }?.visibility
                            ?: ws.deadlines.firstOrNull { it.id == aboutId }?.visibility
                            ?: ws.appointments.firstOrNull { it.id == aboutId }?.visibility
                    }
            }.getOrNull()
        } else {
            null
        }
        return PrivacyPolicy.isSensitive(visibility, *texts)
    }

    private fun buildPublic(
        context: Context,
        channelId: String,
        preview: PrivacyPolicy.LockScreenPreview,
        actions: List<NotificationCompat.Action> = emptyList(),
    ): Notification = NotificationCompat.Builder(context, channelId)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(preview.title)
        .setContentText(preview.text)
        .setSubText(if (preview.sensitive) "Important" else null)
        .setPriority(if (preview.sensitive) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
        .setCategory(if (preview.sensitive) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
        .setAutoCancel(true)
        .apply { actions.forEach { addAction(it) } }
        .build()
}
