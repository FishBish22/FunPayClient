package ru.funpay.client

import android.content.Context
import ru.pomidorka.funpay.Account
import ru.pomidorka.funpay.Message
import ru.pomidorka.funpay.OrderShortcut
import ru.pomidorka.funpay.OrderStatus
import java.util.concurrent.ConcurrentHashMap

/** Настройки автоматизации. Хранятся локально в SharedPreferences «funpay_automation». */
object AutomationStore {
    private const val PREFS = "funpay_automation"

    fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // Автоответчик
    fun autoReplyEnabled(context: Context) = prefs(context).getBoolean("auto_reply", false)

    fun triggers(context: Context): List<Pair<String, String>> =
        prefs(context).getString("triggers", "").orEmpty()
            .split("\n")
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
            .filter { it.first.isNotBlank() && it.second.isNotBlank() }

    // Приветствие
    fun greetingEnabled(context: Context) = prefs(context).getBoolean("greeting", false)

    fun greetingText(context: Context) =
        prefs(context).getString("greeting_text", "Привет! Уже смотрю твой заказ — отвечу в течение пары минут.").orEmpty()

    fun greetingCooldownMillis(context: Context): Long {
        val hours = prefs(context).getString("greeting_hours", "24")?.toFloatOrNull() ?: 24f
        return (hours.coerceAtLeast(0.5f) * 3_600_000f).toLong()
    }

    fun lastGreetedAt(context: Context, chatId: String): Long = prefs(context).getLong("greeted_$chatId", 0L)

    fun markGreeted(context: Context, chatId: String) {
        prefs(context).edit().putLong("greeted_$chatId", System.currentTimeMillis()).apply()
    }

    // Автоподнятие
    fun raiseEnabled(context: Context) = prefs(context).getBoolean("raise", false)

    fun raiseCategories(context: Context): List<Int> =
        prefs(context).getString("raise_categories", "").orEmpty()
            .split(",").mapNotNull { it.trim().toIntOrNull() }.distinct()

    fun raiseIntervalMillis(context: Context): Long {
        val minutes = prefs(context).getString("raise_interval_min", "20")?.toLongOrNull() ?: 20L
        return minutes.coerceAtLeast(1L) * 60_000L
    }

    fun lastRaiseResult(context: Context) = prefs(context).getString("last_raise", null)

    fun setLastRaiseResult(context: Context, text: String) =
        prefs(context).edit().putString("last_raise", text).apply()

    // Автовыдача
    fun deliveryEnabled(context: Context) = prefs(context).getBoolean("delivery", false)

    fun deliveryText(context: Context) =
        prefs(context).getString("delivery_text", "Оплата получена! Отправляю товар — проверь сообщения.").orEmpty()

    fun deliveredOrders(context: Context): Set<String> =
        prefs(context).getStringSet("delivered_orders", emptySet()) ?: emptySet()

    fun markDelivered(context: Context, orderId: String) {
        val set = deliveredOrders(context).toMutableSet()
        if (set.add(orderId)) prefs(context).edit().putStringSet("delivered_orders", set).apply()
    }
}

/** Движок автоматизации: автоответы по триггерам, приветствие с кулдауном, автовыдача после оплаты. */
object FunPayAutomation {
    private val lastReplyAt = ConcurrentHashMap<String, Long>()

    private const val REPLY_COOLDOWN_MILLIS = 15_000L

    suspend fun onNewMessage(context: Context, account: Account, message: Message) {
        try {
            if (message.byBot) return
            if (message.authorId == 0) return
            if (message.authorId == account.id) return
            val text = message.text.trim()
            if (text.isEmpty()) return
            val now = System.currentTimeMillis()
            var replied = false

            if (AutomationStore.autoReplyEnabled(context)) {
                val last = lastReplyAt[message.chatId] ?: 0L
                if (now - last > REPLY_COOLDOWN_MILLIS) {
                    val lower = text.lowercase()
                    val match = AutomationStore.triggers(context).firstOrNull { (keyword, _) ->
                        keyword.isNotBlank() && lower.contains(keyword.lowercase())
                    }
                    if (match != null) {
                        val response = match.second
                            .replace("\$username", message.author ?: "покупатель")
                            .replace("\$date", java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.getDefault()).format(java.util.Date()))
                        try {
                            account.sendMessage(message.chatId, response)
                            lastReplyAt[message.chatId] = now
                            replied = true
                        } catch (_: Exception) { }
                    }
                }
            }

            if (!replied && AutomationStore.greetingEnabled(context)) {
                val last = AutomationStore.lastGreetedAt(context, message.chatId)
                if (now - last > AutomationStore.greetingCooldownMillis(context)) {
                    try {
                        account.sendMessage(message.chatId, AutomationStore.greetingText(context))
                        AutomationStore.markGreeted(context, message.chatId)
                    } catch (_: Exception) { }
                }
            }
        } catch (_: Exception) { }
    }

    suspend fun onOrderStatus(context: Context, account: Account, order: OrderShortcut) {
        try {
            if (!AutomationStore.deliveryEnabled(context)) return
            if (order.status != OrderStatus.PAID) return
            if (AutomationStore.deliveredOrders(context).contains(order.id)) return
            AutomationStore.markDelivered(context, order.id)
            val buyer = order.buyerUsername.ifBlank { return }
            val chat = runCatching { account.getChatByName(buyer) }.getOrNull() ?: return
            val text = AutomationStore.deliveryText(context)
                .replace("\$username", buyer)
                .replace("\$order", order.id)
            runCatching { account.sendMessage(chat.id.toString(), text) }
        } catch (_: Exception) { }
    }
}
