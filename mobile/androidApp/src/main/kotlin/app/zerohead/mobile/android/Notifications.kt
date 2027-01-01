package app.zerohead.mobile.android

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import app.zerohead.mobile.account.ACCOUNT_PATH
import app.zerohead.mobile.account.accountNotice
import app.zerohead.mobile.character.portrait
import app.zerohead.mobile.data.Notifications
import app.zerohead.mobile.lib.LiveCard
import app.zerohead.mobile.lib.PushNotice
import app.zerohead.mobile.lib.unreadableNotice
import app.zerohead.mobile.platform.AndroidKeys
import app.zerohead.mobile.platform.PhoneNotifications
import app.zerohead.mobile.platform.Pressed
import app.zerohead.mobile.platform.SettingsStore
import com.google.android.gms.tasks.Task
import com.google.firebase.installations.FirebaseInstallations
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val ALERTS = "alerts"
private const val LIVE = "live"
private const val PATH = "app.zerohead.mobile.PATH"
private const val COMPANY = "app.zerohead.mobile.COMPANY"
private const val COMPUTER = "app.zerohead.mobile.COMPUTER"

/** The ones that take the place of the one before. Every alert has a number of its own instead. */
private const val REPLACED = 1

/** Firebase Cloud Messaging and Android's own notifications. */
class AndroidNotifications(private val context: Context, private val settings: () -> SettingsStore) : PhoneNotifications {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val next = AtomicInteger((System.currentTimeMillis() / 100 % 1_000_000_000).toInt() + 2)

    override val key = AndroidKeys("zerohead.notifications")
    override val pressed = MutableStateFlow<Pressed?>(null)
    override val accountNews = MutableStateFlow(0)
    override val allowed: Boolean get() = manager.areNotificationsEnabled()

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(LIVE, context.getString(R.string.channel_live), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
            ),
        )
    }

    override suspend fun register(): String = try {
        // Registered already, Firebase waits for its own work here, and refuses to on the main thread.
        withContext(Dispatchers.IO) {
            val messaging = FirebaseMessaging.getInstance()
            // Off until here (in the manifest), so an app without notifications tells Google nothing.
            messaging.isAutoInitEnabled = true
            messaging.register().done()
            FirebaseInstallations.getInstance().id.done()
        }
    } catch (error: java.util.concurrent.CancellationException) {
        throw error
    } catch (error: Exception) {
        throw IllegalStateException("Google’s notification service did not answer. Check your connection, and that Google Play services is on, then try again.", error)
    }

    override suspend fun unregister(): Unit = withContext(Dispatchers.IO) {
        val messaging = FirebaseMessaging.getInstance()
        messaging.isAutoInitEnabled = false
        messaging.unregister().done()
        FirebaseInstallations.getInstance().delete().done()
        Unit
    }

    override fun clear() = manager.cancelAll()

    override fun openSettings() = context.startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    /** Null when they cannot be drawn: the words are enough. */
    private suspend fun faces(card: LiveCard): Faces? {
        val look = card.look ?: return null
        val (large, small) = context.faceSides()
        return try {
            Faces(portrait(look, card.mood, large, false, settings()), portrait(look, card.mood, small, true, settings()))
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    suspend fun show(notice: PushNotice) {
        if (notice.close) return manager.cancel(notice.tag, REPLACED)
        if (!allowed) return
        val live = notice.tag != null
        val tag = notice.tag ?: "unreadable".takeIf { notice === unreadableNotice } ?: "account".takeIf { notice.path == ACCOUNT_PATH }
        val id = if (tag == null) next.getAndIncrement() else REPLACED
        fun open(path: String?): PendingIntent {
            val open = Intent(context, MainActivity::class.java).putExtra(PATH, path ?: notice.path).putExtra(COMPANY, notice.company).putExtra(COMPUTER, notice.computer)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            // Android tells two apart by this number, and not by where they lead.
            val request = if (tag == null) id else (tag + path.orEmpty()).hashCode()
            return PendingIntent.getActivity(context, request, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val card = notice.card
        val faces = card?.let { faces(it) }
        fun build(title: String, body: String) = Notification.Builder(context, if (live) LIVE else ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(!live)
            .setOnlyAlertOnce(tag != null && notice.path != ACCOUNT_PATH)
        // What a locked phone shows is the owner's choice in Android. Without it only that there is something.
        manager.notify(
            tag, id,
            build(notice.title, notice.body.replace('\n', ' '))
                // The name of the computer, beside the app's own.
                .setSubText(notice.from)
                .setStyle(Notification.BigTextStyle().bigText(notice.body))
                .setContentIntent(open(null))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(build("zerohead", if (live) "Your agents are at work." else unreadableNotice.body).build())
                .apply { if (card != null) liveCard(context, card, faces, ::open) }
                .build(),
        )
    }

    /** Called with what started the app or brought it back. The app checks the path itself. */
    fun opened(intent: Intent) {
        val path = intent.getStringExtra(PATH) ?: return
        pressed.value = Pressed(path, intent.getStringExtra(COMPANY), intent.getStringExtra(COMPUTER))
        intent.removeExtra(PATH)
    }
}

/** What Google hands over, also while the app is closed. It has about ten seconds for each. */
// The address is an installation ID (onRegistered). The check only knows the older onNewToken.
@SuppressLint("MissingFirebaseInstanceTokenRefresh")
class ZeroheadMessages : FirebaseMessagingService() {
    private val app get() = application as ZeroheadApplication

    override fun onMessageReceived(message: RemoteMessage) {
        // From the service itself, which only says that something about the account changed.
        if (message.data["account"] != null) return account()
        show(message.data["m"])
    }

    /** Too many waited while the phone was away, and Google dropped them. */
    override fun onDeletedMessages() {
        show(null)
    }

    private fun account() {
        app.notifications?.accountNews?.update { it + 1 }
        val notice = runCatching { runBlocking { withTimeoutOrNull(8_000) { accountNotice(app.platform) } } }.getOrNull()
        if (notice != null) runBlocking { app.notifications?.show(notice) }
    }

    private fun show(message: String?) {
        // The phone's key storage can fail. That is no reason for the app to stop.
        val notice = runCatching { runBlocking { app.inbox?.open(message) } }.getOrDefault(unreadableNotice)
        if (notice != null) runBlocking { app.notifications?.show(notice) }
    }

    override fun onRegistered(installationId: String) {
        // Without the service it is told again the next time the app opens.
        app.scope.launch {
            val _ = runCatching { app.inbox?.moved(installationId) }
        }
    }
}

private suspend fun <T> Task<T>.done(): T = suspendCancellableCoroutine { waiting ->
    addOnCompleteListener { task ->
        val error = task.exception
        if (!waiting.isActive) return@addOnCompleteListener
        if (error != null) waiting.resumeWithException(error) else waiting.resume(task.result)
    }
}
