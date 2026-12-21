package ru.funpay.client

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import ru.pomidorka.funpay.Account
import ru.pomidorka.funpay.NewMessageEvent
import ru.pomidorka.funpay.NewOrderEvent
import ru.pomidorka.funpay.OrderStatusChangedEvent
import ru.pomidorka.funpay.Runner
import okhttp3.Interceptor

class FunPayMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var account: Account? = null
    private var runner: Runner? = null
    private var client: HttpClient? = null
    private var raiseJob: kotlinx.coroutines.Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, notification("Ожидание подключения к FunPay"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences("funpay_session", MODE_PRIVATE)
        val key = prefs.getString("golden_key", null)
        val cookies = prefs.getString("cookie_header", null)
        val userAgent = prefs.getString("user_agent", null)
        if (key.isNullOrBlank() || cookies.isNullOrBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (runner != null) return START_STICKY

        scope.launch {
            try {
                val http = HttpClient(OkHttp) {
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
                client = http
                val acc = Account(goldenKey = key, userAgent = userAgent, timeoutMillis = 30_000, client = http)
                acc.get(updatePhpSession = true)
                account = acc
                val monitor = Runner(acc, loadMessages = true, loadOrders = true)
                runner = monitor
                updateNotification("Мониторинг сообщений и заказов активен")
                startRaiseLoop()
                for (event in monitor.listen(requestsDelay = 20, ignoreExceptions = false)) {
                    when (event) {
                        is NewMessageEvent -> {
                            val msg = event.message
                            if (msg.authorId != acc.id) {
                                FunPayAutomation.onNewMessage(this@FunPayMonitorService, acc, msg)
                                notifyEvent(
                                    "Новое сообщение: ${msg.authorName ?: "Покупатель"}",
                                    msg.text.ifBlank { "Получено новое сообщение" },
                                    "message-${msg.chatId}"
                                )
                            }
                        }
                        is NewOrderEvent -> {
                            FunPayAutomation.onOrderStatus(this@FunPayMonitorService, acc, event.order)
                            notifyEvent(
                                "Новый заказ #${event.order.id}",
                                "${event.order.buyerUsername}: ${event.order.description}",
                                "order-${event.order.id}"
                            )
                        }
                        is OrderStatusChangedEvent -> {
                            FunPayAutomation.onOrderStatus(this@FunPayMonitorService, acc, event.order)
                            notifyEvent(
                                "Изменился заказ #${event.order.id}",
                                "Новый статус: ${event.order.status}",
                                "status-${event.order.id}"
                            )
                        }
                        else -> Unit
                    }
                }
                throw IllegalStateException("Мониторинг FunPay неожиданно завершился")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                raiseJob?.cancel()
                raiseJob = null
                runner?.close()
                runner = null
                account?.close()
                account = null
                client?.close()
                client = null
                val reason = error.message?.take(100)?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                updateNotification("Ошибка FunPay: $reason. Переподключение через 30 секунд.")
                delay(30_000)
                if (scope.isActive) {
                    val restart = Intent(this@FunPayMonitorService, FunPayMonitorService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(restart) else startService(restart)
                }
            }
        }
        return START_STICKY
    }

    private fun startRaiseLoop() {
        raiseJob?.cancel()
        raiseJob = scope.launch {
            var lastRun = 0L
            while (isActive) {
                delay(30_000L)
                try {
                    val ctx = this@FunPayMonitorService
                    if (!AutomationStore.raiseEnabled(ctx)) continue
                    val interval = AutomationStore.raiseIntervalMillis(ctx)
                    val now = System.currentTimeMillis()
                    if (now - lastRun < interval) continue
                    lastRun = now
                    val acc = account ?: continue
                    val categories = AutomationStore.raiseCategories(ctx)
                    val stamp = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
                    if (categories.isEmpty()) {
                        AutomationStore.setLastRaiseResult(ctx, "$stamp: укажи ID категорий во вкладке «Управление»")
                    } else {
                        val results = categories.map { categoryId ->
                            val attempt = runCatching { acc.raiseLots(categoryId) }
                            if (attempt.isSuccess) "кат. $categoryId ✓"
                            else "кат. $categoryId ✗ " + (attempt.exceptionOrNull()?.message?.take(48) ?: "ошибка")
                        }
                        AutomationStore.setLastRaiseResult(ctx, "$stamp: " + results.joinToString("; "))
                    }
                } catch (_: Exception) {
                    delay(60_000L)
                }
            }
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "FunPay мониторинг", NotificationManager.IMPORTANCE_DEFAULT)
            channel.description = "Новые сообщения и изменения заказов"
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("FunPay Client")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("FunPay Client")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .build()
        }
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun notifyEvent(title: String, text: String, tag: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(tag, tag.hashCode(), notificationEvent(title, text))
    }

    private fun notificationEvent(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(text.take(180))
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(text.take(180))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ limits background dataSync foreground-service runtime.
        stopSelf()
    }

    override fun onDestroy() {
        runner?.close()
        account?.close()
        client?.close()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "funpay_background_monitor"
        private const val NOTIFICATION_ID = 7102
    }
}
