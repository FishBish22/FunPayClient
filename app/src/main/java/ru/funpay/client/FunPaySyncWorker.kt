package ru.funpay.client

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import ru.pomidorka.funpay.Account

/**
 * Durable fallback sync. The foreground Runner provides near-real-time events while
 * Android allows it; this worker catches up after process/device restarts.
 */
class FunPaySyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = applicationContext.getSharedPreferences("funpay_session", Context.MODE_PRIVATE)
        val key = prefs.getString("golden_key", null)
        val cookies = prefs.getString("cookie_header", null)
        val userAgent = prefs.getString("user_agent", null)
        if (key.isNullOrBlank() || cookies.isNullOrBlank()) return@withContext Result.failure()

        val client = HttpClient(OkHttp) {
            engine {
                config {
                    addInterceptor(Interceptor { chain ->
                        val request = chain.request()
                        if (request.url.host == "funpay.com" || request.url.host.endsWith(".funpay.com")) {
                            val merged = linkedMapOf<String, String>()
                            (cookies + ";" + request.header("Cookie").orEmpty()).split(";").forEach { item ->
                                val name = item.substringBefore("=").trim()
                                if (name.isNotBlank() && "=" in item) merged[name] = item.substringAfter("=").trim()
                            }
                            chain.proceed(request.newBuilder()
                                .header("Cookie", merged.entries.joinToString("; ") { "${it.key}=${it.value}" })
                                .apply { userAgent?.let { header("User-Agent", it) } }
                                .build())
                        } else chain.proceed(request)
                    })
                }
            }
        }
        val account = Account(goldenKey = key, userAgent = userAgent, timeoutMillis = 25_000, client = client)
        try {
            account.get(updatePhpSession = true)
            val chats = account.requestChats()
            val orders = account.getSells(includePaid = true, includeClosed = true, includeRefunded = true).second

            val oldUnread = prefs.getStringSet(KEY_UNREAD, null)
            val currentUnread = chats.filter { it.unread }.map { it.id.toString() }.toSet()
            val oldOrders = prefs.getStringSet(KEY_ORDERS, null)
            val currentOrders = orders.map { it.id }.toSet()

            // First successful run only seeds the snapshot, avoiding a burst of old alerts.
            if (oldUnread != null) {
                val newUnread = currentUnread - oldUnread
                newUnread.forEach { id ->
                    val chat = chats.firstOrNull { it.id.toString() == id }
                    notify(
                        "Новое непрочитанное сообщение",
                        chat?.name?.takeIf { it.isNotBlank() } ?: "Покупатель",
                        "message-$id"
                    )
                }
            }
            if (oldOrders != null) {
                (currentOrders - oldOrders).forEach { id ->
                    val order = orders.firstOrNull { it.id == id }
                    notify(
                        "Новый заказ #$id",
                        order?.let { "${it.buyerUsername}: ${it.description}" } ?: "Открой приложение, чтобы посмотреть заказ",
                        "order-$id"
                    )
                }
            }

            prefs.edit()
                .putStringSet(KEY_UNREAD, currentUnread)
                .putStringSet(KEY_ORDERS, currentOrders)
                .putLong("last_background_sync", System.currentTimeMillis())
                .apply()
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            account.close()
            client.close()
        }
    }

    private fun notify(title: String, body: String, tag: String) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Фоновая синхронизация FunPay", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_tab", "Чаты")
        }
        val pending = PendingIntent.getActivity(
            applicationContext, tag.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(body.take(180))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        manager.notify(tag, tag.hashCode(), notification)
    }

    companion object {
        private const val CHANNEL_ID = "funpay_periodic_sync"
        private const val KEY_UNREAD = "background_unread_chats"
        private const val KEY_ORDERS = "background_known_orders"
    }
}
