package app.intercomm

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import kotlinx.coroutines.flow.MutableStateFlow

/** One notification per chat for its newest message, and others for calls. */
class MessageNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH),
        )
        manager.createNotificationChannel(
            NotificationChannel(CALL_CHANNEL, "Group calls starting", NotificationManager.IMPORTANCE_HIGH),
        )
        manager.createNotificationChannel(
            NotificationChannel(RING_CHANNEL, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null) // [ringPhone] does both.
                enableVibration(false)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL, "Alerts to everyone", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null) // [soundAlert] does both.
                enableVibration(false)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            },
        )
    }

    /** Over the lock screen, or above other apps. The sound is [soundAlert]. */
    @SuppressLint("MissingPermission")
    fun alert(alert: Alert, sender: String) {
        val open = PendingIntent.getActivity(
            context, 3, Intent(context, RingActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            ALERT_NOTIFICATION_ID,
            NotificationCompat.Builder(context, ALERT_CHANNEL)
                .setSmallIcon(R.drawable.ic_alert)
                .setContentTitle(alert.text)
                .setContentText("Alert from $sender")
                .setColor(0xFFC92A2A.toInt())
                .setFullScreenIntent(open, true)
                .setContentIntent(open)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .build(),
        )
    }

    fun alertHandled() = manager.cancel(ALERT_NOTIFICATION_ID)

    @SuppressLint("MissingPermission") // Without the permission Android just doesn't show it.
    fun show(message: Message, crew: List<Member>, groups: List<Group>) {
        if (message.chat == openChat) return
        val sender = crew.find { it.id == message.sender }?.name ?: "Someone"
        val group = groups.find { it.chat == message.chat }
        val open = PendingIntent.getActivity(
            context, message.chat.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(EXTRA_CHAT, message.chat),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            message.chat, NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_chat)
                .setContentTitle(group?.name ?: sender)
                .setContentText(if (group == null) message.text else "$sender: ${message.text}")
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    /** While the app is on screen its own banner shows this. */
    @SuppressLint("MissingPermission")
    fun callStarted(call: Call, crew: List<Member>, groups: List<Group>, silent: Boolean = false) {
        if (appVisible.value) return
        val group = groups.find { it.chat == call.chat } ?: return
        fun open(join: Boolean) = PendingIntent.getActivity(
            context, call.chat.hashCode() * 31 + if (join) 1 else 2,
            Intent(context, MainActivity::class.java).putExtra(EXTRA_CHAT, call.chat).putExtra(EXTRA_JOIN, join),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val starter = crew.find { it.id == call.startedBy }?.name ?: "someone"
        manager.notify(
            call.chat, CALL_NOTIFICATION_ID,
            NotificationCompat.Builder(context, CALL_CHANNEL)
                .setSmallIcon(R.drawable.ic_phone_fill)
                .setContentTitle("${group.name} call")
                .setContentText("Started by $starter")
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setContentIntent(open(join = false))
                .addAction(0, "Join", open(join = true))
                .setSilent(silent)
                .setAutoCancel(true)
                .build(),
        )
    }

    /** Rings over the lock screen, or shows Decline and Answer above other apps. The sound is [ringPhone]. */
    @SuppressLint("MissingPermission")
    fun ringing(name: String, text: String) {
        fun open(accept: Boolean) = PendingIntent.getActivity(
            context, if (accept) 1 else 2,
            Intent(context, RingActivity::class.java).putExtra(RingActivity.EXTRA_ACCEPT, accept),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val caller = Person.Builder().setName(name).setImportant(true).build()
        manager.notify(
            RING_NOTIFICATION_ID,
            NotificationCompat.Builder(context, RING_CHANNEL)
                .setSmallIcon(R.drawable.ic_phone_fill)
                .setContentText(text)
                .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, ShiftService.declineCall(context), open(true)))
                .setFullScreenIntent(open(false), true)
                .setContentIntent(open(false))
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .build(),
        )
    }

    fun stoppedRinging() = manager.cancel(RING_NOTIFICATION_ID)

    @SuppressLint("MissingPermission")
    fun missed(chat: String) = manager.notify(
        chat, MISSED_NOTIFICATION_ID,
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_phone_fill)
            .setContentTitle(personName(chat))
            .setContentText("Missed private call")
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, chat.hashCode(),
                    Intent(context, MainActivity::class.java).putExtra(EXTRA_CHAT, chat),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .setAutoCancel(true)
            .build(),
    )

    @SuppressLint("MissingPermission")
    fun lostTeam(name: String) = manager.notify(
        LOST_NOTIFICATION_ID,
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_radio)
            .setContentTitle("You're no longer in $name")
            .setContentText("You won't get its chats or calls")
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setAutoCancel(true)
            .build(),
    )

    fun callEnded(chat: String) = manager.cancel(chat, CALL_NOTIFICATION_ID)

    companion object {
        const val EXTRA_JOIN = "join"
        private const val CALL_CHANNEL = "group-calls"
        private const val CALL_NOTIFICATION_ID = 4
        private const val RING_CHANNEL = "incoming-calls"
        private const val RING_NOTIFICATION_ID = 5
        private const val MISSED_NOTIFICATION_ID = 6
        private const val LOST_NOTIFICATION_ID = 7
        private const val ALERT_CHANNEL = "alerts"
        private const val ALERT_NOTIFICATION_ID = 8
        val appVisible = MutableStateFlow(false)
        const val EXTRA_CHAT = "chat"
        private const val CHANNEL = "messages"
        private const val NOTIFICATION_ID = 3

        /** The chat on screen, which needs no notifications. */
        @Volatile private var openChat: String? = null

        fun opened(context: Context, chat: String) {
            openChat = chat
            context.getSystemService(NotificationManager::class.java).run {
                cancel(chat, NOTIFICATION_ID)
                cancel(chat, CALL_NOTIFICATION_ID)
                cancel(chat, MISSED_NOTIFICATION_ID)
            }
        }

        fun closed(chat: String) {
            if (openChat == chat) openChat = null
        }
    }
}
