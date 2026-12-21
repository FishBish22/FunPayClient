package ru.funpay.client

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import android.text.Html
import android.graphics.Typeface
import android.widget.ImageView
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.pomidorka.funpay.Account
import ru.pomidorka.funpay.ChatShortcut
import ru.pomidorka.funpay.SubCategoryType
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import okhttp3.Interceptor
import coil.load
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var webView: WebView
    private lateinit var authRoot: LinearLayout
    private lateinit var authStatusText: TextView
    private lateinit var statusText: TextView
    private var currentTab = "Чаты"
    private val navViews = mutableMapOf<String, TextView>()
    private var apiAccount: Account? = null
    private var apiService: FunPayApiService? = null
    private var cachedChats: List<ChatShortcut>? = null
    private var chatsLoading = false
    private var ordersLoading = false
    private var chatQuery = ""
    private var chatHistoryRequestId = 0
    private val avatarCache = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private val avatarRequests = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
    private var connectingKey: String? = null
    private var lastAttemptedKey: String? = null
    private var apiErrorText: String? = null
    private var authMode = false
    private var settingsMode = false
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var chatListContainer: LinearLayout? = null
    private var ordersListContainer: LinearLayout? = null
    private var lotsListContainer: LinearLayout? = null
    private var chatMessagesContainer: LinearLayout? = null
    private var activeChatId: Int? = null
    private var activeChatName: String = "Покупатель"
    private val pickImageRequestCode = 7104
    private val favoriteChatIds = mutableSetOf<Int>()

    private val pageUrl = "https://funpay.com/"
    private val chatsUrl = "https://funpay.com/chat/"

    private val bg = Color.rgb(240, 243, 248)
    private val panel = Color.WHITE
    private val muted = Color.rgb(96, 106, 124)
    private val accent = Color.rgb(48, 119, 255)
    private val white = Color.rgb(17, 24, 39)
    private val cardBorder = Color.rgb(223, 230, 240)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7103)
        }
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                if (Build.VERSION.SDK_INT >= 26) android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        CookieManager.getInstance().setAcceptCookie(true)
        favoriteChatIds.addAll(getSharedPreferences("funpay_ui", MODE_PRIVATE).getStringSet("favorite_chats", emptySet()).orEmpty().mapNotNull { it.toIntOrNull() })
        buildShell()

        webView = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val key = readGoldenKey()
                    if (!key.isNullOrBlank()) {
                        authStatusText.text = "Сессия найдена • подключаем API"
                        if (apiAccount == null && connectingKey != key && lastAttemptedKey != key) connectApi(key)
                    } else {
                        authStatusText.text = "Войдите в аккаунт FunPay"
                    }
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame == true) {
                        Toast.makeText(this@MainActivity, "Не удалось загрузить страницу. Проверьте интернет.", Toast.LENGTH_LONG).show()
                    }
                }
            }
            webChromeClient = WebChromeClient()
        }
        if (savedInstanceState != null) webView.restoreState(savedInstanceState)
        showTab("Чаты")
        readGoldenKey()?.let { connectApi(it) }
    }

    private fun buildShell() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            fitsSystemWindows = true
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(12))
            background = rounded(bg, 0)
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(this).apply {
            text = "FunPay"
            textSize = 25f
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = -.03f
        }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(TextView(this).apply {
            text = "⚙"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(white)
            background = rounded(panel, 15)
            contentDescription = "Настройки"
            setOnClickListener { showSettings() }
        }, LinearLayout.LayoutParams(dp(42), dp(42)))
        header.addView(top)
        statusText = TextView(this).apply {
            text = "Подключаемся…"
            textSize = 12f
            setTextColor(muted)
            setPadding(0, dp(5), 0, 0)
        }
        header.addView(statusText)
        root.addView(header)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(8))
            clipToPadding = false
        }
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setBackgroundColor(panel)
        }
        val navItems = listOf("Чаты" to "▣", "Заказы" to "▤", "Лоты" to "◇", "Управление" to "⚙", "Профиль" to "♙")
        navItems.forEach { (label, glyph) ->
            val item = TextView(this).apply {
                text = "$glyph\n$label"
                gravity = Gravity.CENTER
                textSize = 12f
                setLineSpacing(dp(2).toFloat(), 1f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (label == currentTab) Color.WHITE else muted)
                setPadding(dp(8), dp(7), dp(8), dp(7))
                background = rounded(if (label == currentTab) Color.rgb(35, 91, 190) else Color.TRANSPARENT, 14)
                contentDescription = "Раздел: $label"
                setOnClickListener { showTab(label) }
            }
            navViews[label] = item
            nav.addView(item, LinearLayout.LayoutParams(0, dp(54), 1f).apply {
                leftMargin = dp(4)
                rightMargin = dp(4)
            })
        }
        root.addView(nav, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    private fun showTab(tab: String) {
        authMode = false
        settingsMode = false
        if (root.parent == null) setContentView(root)
        currentTab = tab
        navViews.forEach { (label, view) ->
            view.background = rounded(if (label == tab) Color.rgb(35, 91, 190) else Color.TRANSPARENT, 14)
            view.setTextColor(if (label == tab) Color.WHITE else muted)
        }
        content.removeAllViews()
        when (tab) {
            "Чаты" -> showChats()
            "Заказы" -> showOrders()
            "Лоты" -> showLots()
            "Управление" -> showControl()
            else -> showProfile()
        }
    }

    private fun showHome() {
        val scroll = ScrollView(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(column)
        column.addView(card("Добро пожаловать", "Управляйте переписками и заказами FunPay в одном месте. Сейчас приложение работает в безопасном ручном режиме."))
        column.addView(section("Быстрый доступ"))
        column.addView(actionCard("Диалоги покупателей", "Открыть переписки на FunPay", "Открыть") { showTab("Чаты") })
        column.addView(actionCard("Войти в аккаунт", "Авторизация на официальном сайте FunPay", "Войти") { openWeb(pageUrl) })
        column.addView(section("Состояние подключения"))
        column.addView(card("FunPay Web", "Данные входа хранятся только в локальной WebView-сессии приложения."))
        content.addView(scroll)
    }

    private fun showChats() {
        if (apiAccount == null) {
            content.addView(card("Нет подключения", "Войди в FunPay в разделе «Профиль», чтобы увидеть свои диалоги."))
            content.addView(primaryButton("Перейти в профиль") { showTab("Профиль") })
            return
        }

        val scroll = ScrollView(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(card("Сообщения", "Твои переписки с покупателями. Нажми на диалог, чтобы открыть чат."))
        val search = EditText(this).apply {
            hint = "Поиск по покупателям и сообщениям"
            textSize = 14f
            setTextColor(white)
            setHintTextColor(muted)
            setSingleLine(true)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(panel, 14)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    chatQuery = s?.toString().orEmpty()
                    cachedChats?.let(::renderChats)
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
        }
        column.addView(search, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        column.addView(secondaryButton("Обновить список") { loadChatsFromApi() })
        chatListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(chatListContainer)
        scroll.addView(column)
        content.addView(scroll)
        cachedChats?.let(::renderChats) ?: loadChatsFromApi()
    }

    private fun renderChats(chats: List<ChatShortcut>) {
        val target = chatListContainer ?: return
        target.removeAllViews()
        val query = chatQuery.trim()
        val visibleChats = (if (query.isBlank()) chats else chats.filter {
            it.name.orEmpty().contains(query, ignoreCase = true) || it.lastMessageText.contains(query, ignoreCase = true)
        }).sortedWith(compareByDescending<ChatShortcut> { it.id in favoriteChatIds }.thenByDescending { it.unread })
        if (visibleChats.isEmpty()) {
            target.addView(if (query.isBlank()) card("Пока нет диалогов", "FunPay не вернул сохранённые чаты для этого аккаунта.") else card("Ничего не найдено", "Попробуй изменить запрос поиска."))
        } else {
            visibleChats.forEach { chat ->
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(13), dp(12), dp(13), dp(12))
                    background = rounded(panel, 17)
                    isClickable = true
                    setOnClickListener { openChat(chat.id, chat.name ?: "Покупатель") }
                }
                val chatAvatar = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = rounded(Color.rgb(222, 229, 240), 50)
                    clipToOutline = true
                    contentDescription = "Аватар: ${chat.name ?: "Покупатель"}"
                    setImageDrawable(android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(Color.rgb(222, 229, 240))
                    })
                }
                item.addView(chatAvatar, LinearLayout.LayoutParams(dp(46), dp(46)))
                val avatarUrl = Regex("""(?is)media-user-photo.*?<img[^>]+src=["']([^"']+)["']""")
                    .find(chat.html)?.groupValues?.getOrNull(1)
                    ?: Regex("""(?is)<img[^>]+src=["']([^"']+)["']""").find(chat.html)?.groupValues?.getOrNull(1)
                if (!avatarUrl.isNullOrBlank()) chatAvatar.load(avatarUrl) { crossfade(true) }
                val details = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, dp(8), 0)
                }
                val titleRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                titleRow.addView(TextView(this).apply {
                    text = chat.name ?: "Покупатель"
                    textSize = 14f
                    setTextColor(white)
                    setTypeface(null, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (chat.unread) titleRow.addView(TextView(this).apply {
                    text = "НОВОЕ"
                    textSize = 9f
                    setTextColor(Color.WHITE)
                    setPadding(dp(7), dp(4), dp(7), dp(4))
                    background = rounded(accent, 8)
                })
                details.addView(titleRow)
                details.addView(TextView(this).apply {
                    text = chat.lastMessageText.ifBlank { "Открыть переписку" }
                    textSize = 12f
                    setTextColor(muted)
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, dp(5), 0, 0)
                })
                item.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                item.addView(TextView(this).apply {
                    text = if (chat.id in favoriteChatIds) "★" else "☆"
                    textSize = 21f
                    gravity = Gravity.CENTER
                    setTextColor(if (chat.id in favoriteChatIds) Color.rgb(255, 196, 72) else muted)
                    contentDescription = if (chat.id in favoriteChatIds) "Убрать из избранного" else "В избранное"
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    setOnClickListener { view ->
                        if (!favoriteChatIds.add(chat.id)) favoriteChatIds.remove(chat.id)
                        getSharedPreferences("funpay_ui", MODE_PRIVATE).edit()
                            .putStringSet("favorite_chats", favoriteChatIds.map { it.toString() }.toSet()).apply()
                        renderChats(chats)
                    }
                })
                item.addView(TextView(this).apply {
                    text = "›"
                    textSize = 24f
                    setTextColor(accent)
                })
                item.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
                target.addView(item)
            }
        }
        statusText.text = "API подключён • диалогов: ${chats.size}" + if (query.isBlank()) "" else " • найдено: ${visibleChats.size}"
    }

    private fun loadChatsFromApi() {
        val account = apiAccount ?: return
        if (chatsLoading) return
        chatsLoading = true
        statusText.text = "Загружаем диалоги FunPay…"
        chatListContainer?.removeAllViews()
        chatListContainer?.addView(card("Загрузка диалогов…", "Запрашиваем список переписок FunPay."))
        appScope.launch {
            try {
                val service = apiService ?: throw IllegalStateException("API-сервис не подключён")
                if (service !== apiService || account !== apiAccount) return@launch
                val chats = service.requestChats(forceRefresh = true)
                cachedChats = chats
                renderChats(chats)
            } catch (error: Exception) {
                statusText.text = "Ошибка загрузки диалогов"
                chatListContainer?.removeAllViews()
                chatListContainer?.addView(card("Не удалось загрузить чаты", error.message ?: "Ошибка FunPay API"))
                Toast.makeText(this@MainActivity, error.message ?: "Ошибка FunPay API", Toast.LENGTH_LONG).show()
            } finally {
                chatsLoading = false
            }
        }
    }

    private fun openChat(chatId: Int, chatName: String) {
        activeChatId = chatId
        activeChatName = chatName
        chatListContainer = null
        chatMessagesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(8))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(secondaryButton("← Диалоги") { showTab("Чаты") }, LinearLayout.LayoutParams(-2, -2))
        header.addView(TextView(this).apply {
            text = chatName
            textSize = 17f
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(secondaryButton("↻") { loadChatHistory(chatId, chatName) })

        val scroll = ScrollView(this)
        scroll.addView(chatMessagesContainer)
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val messageInput = EditText(this).apply {
            tag = "active_chat_composer"
            hint = "Сообщение покупателю…"
            textSize = 14f
            setTextColor(white)
            setHintTextColor(muted)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(panel, 14)
            minHeight = dp(48)
        }
        composer.addView(secondaryButton("＋") {
            showMessageTemplates(messageInput)
        }, LinearLayout.LayoutParams(dp(44), dp(48)).apply { rightMargin = dp(5) })
        composer.addView(secondaryButton("📎") {
            val picker = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }
            @Suppress("DEPRECATION")
            startActivityForResult(Intent.createChooser(picker, "Выбрать изображение"), pickImageRequestCode)
        }, LinearLayout.LayoutParams(dp(44), dp(48)).apply { rightMargin = dp(5) })
        composer.addView(messageInput, LinearLayout.LayoutParams(0, -2, 1f))
        composer.addView(primaryButton("➤") {
            val text = messageInput.text.toString().trim()
            if (text.isNotEmpty()) {
                val account = apiAccount
                if (account == null) {
                    Toast.makeText(this, "Сначала подключите FunPay API", Toast.LENGTH_SHORT).show()
                } else {
                    messageInput.isEnabled = false
                    appScope.launch {
                        try {
                            val service = apiService ?: throw IllegalStateException("API-сервис не подключён")
                            service.execute { it.sendMessage(chatId.toString(), text) }
                            messageInput.setText("")
                            loadChatHistory(chatId, chatName)
                            Toast.makeText(this@MainActivity, "Сообщение отправлено", Toast.LENGTH_SHORT).show()
                        } catch (error: Exception) {
                            Toast.makeText(this@MainActivity, error.message ?: "Не удалось отправить сообщение", Toast.LENGTH_LONG).show()
                        } finally {
                            messageInput.isEnabled = true
                        }
                    }
                }
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })

        content.removeAllViews()
        content.addView(header)
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        content.addView(composer)
        loadChatHistory(chatId, chatName)
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pickImageRequestCode || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val chatId = activeChatId ?: return
        val chatName = activeChatName
        val service = apiService ?: run {
            Toast.makeText(this, "Сначала подключите FunPay API", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Подготавливаем изображение…", Toast.LENGTH_SHORT).show()
        appScope.launch {
            try {
                val pngBytes = withContext(Dispatchers.IO) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("Не удалось прочитать изображение")
                    var sample = 1
                    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
                    val options = BitmapFactory.Options().apply { inSampleSize = sample }
                    val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                        ?: throw IllegalArgumentException("Не удалось открыть файл")
                    try {
                        ByteArrayOutputStream().use { output ->
                            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw IllegalStateException("Не удалось подготовить PNG")
                            output.toByteArray()
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
                if (pngBytes.size > 10 * 1024 * 1024) throw IllegalArgumentException("Изображение после обработки больше 10 МБ")
                service.execute { it.sendImage(chatId.toString(), pngBytes, "funpay_image.png", chatName) }
                if (activeChatId == chatId) loadChatHistory(chatId, chatName)
                Toast.makeText(this@MainActivity, "Изображение отправлено", Toast.LENGTH_SHORT).show()
            } catch (error: Exception) {
                Toast.makeText(this@MainActivity, "Не удалось отправить изображение: ${error.message ?: "ошибка API"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showMessageTemplates(target: EditText) {
        val prefs = getSharedPreferences("funpay_ui", MODE_PRIVATE)
        val defaults = listOf(
            "Здравствуйте! Сейчас проверю ваш заказ.",
            "Спасибо за покупку! Если будут вопросы — пишите.",
            "Готово, товар выдан. Хорошего дня!",
            "Пожалуйста, подтвердите получение заказа."
        )
        val saved = prefs.getStringSet("message_templates", null)?.toList()?.sorted()
        val templates = (saved ?: defaults).toMutableList()
        val labels = (templates + "＋ Добавить свой шаблон" + "⚙ Управление шаблонами").toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Шаблоны сообщений")
            .setItems(labels) { _, index ->
                when {
                    index < templates.size -> {
                        target.setText(templates[index])
                        target.setSelection(target.text.length)
                        target.requestFocus()
                    }
                    index == templates.size -> editMessageTemplate(null)
                    else -> manageMessageTemplates(templates)
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun editMessageTemplate(existing: String?) {
        val input = EditText(this).apply {
            setText(existing.orEmpty())
            hint = "Текст шаблона"
            setTextColor(white)
            setHintTextColor(muted)
            minLines = 2
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "Новый шаблон" else "Изменить шаблон")
            .setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить") { _, _ ->
                val value = input.text.toString().trim()
                if (value.isBlank()) {
                    Toast.makeText(this, "Текст шаблона пустой", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val prefs = getSharedPreferences("funpay_ui", MODE_PRIVATE)
                val current = prefs.getStringSet("message_templates", null)?.toMutableSet()
                    ?: mutableSetOf(
                        "Здравствуйте! Сейчас проверю ваш заказ.",
                        "Спасибо за покупку! Если будут вопросы — пишите.",
                        "Готово, товар выдан. Хорошего дня!",
                        "Пожалуйста, подтвердите получение заказа."
                    )
                existing?.let { current.remove(it) }
                current.add(value)
                prefs.edit().putStringSet("message_templates", current).apply()
                Toast.makeText(this, "Шаблон сохранён", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun manageMessageTemplates(templates: List<String>) {
        if (templates.isEmpty()) {
            Toast.makeText(this, "Нет сохранённых шаблонов", Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Выбери шаблон для изменения")
            .setItems(templates.toTypedArray()) { _, index ->
                val selected = templates[index]
                MaterialAlertDialogBuilder(this)
                    .setTitle("Шаблон")
                    .setItems(arrayOf("Изменить", "Удалить")) { _, action ->
                        if (action == 0) editMessageTemplate(selected)
                        else MaterialAlertDialogBuilder(this)
                            .setTitle("Удалить шаблон?")
                            .setMessage(selected)
                            .setNegativeButton("Отмена", null)
                            .setPositiveButton("Удалить") { _, _ ->
                                val current = getSharedPreferences("funpay_ui", MODE_PRIVATE)
                                    .getStringSet("message_templates", null)?.toMutableSet() ?: mutableSetOf()
                                current.remove(selected)
                                getSharedPreferences("funpay_ui", MODE_PRIVATE).edit()
                                    .putStringSet("message_templates", current).apply()
                                Toast.makeText(this, "Шаблон удалён", Toast.LENGTH_SHORT).show()
                            }.show()
                    }.show()
            }
            .show()
    }

    private fun loadChatHistory(chatId: Int, chatName: String) {
        val account = apiAccount ?: return
        val target = chatMessagesContainer ?: return
        val requestId = ++chatHistoryRequestId
        target.removeAllViews()
        target.addView(card("Загрузка переписки…", "Получаем сообщения FunPay."))
        appScope.launch {
            try {
                val service = apiService ?: throw IllegalStateException("API-сервис не подключён")
                val messages = service.execute { api ->
                    api.getChatHistory(
                        chatId = chatId.toString(),
                        lastMessageId = Long.MAX_VALUE,
                        interlocutorUsername = chatName,
                        fromId = 0
                    )
                }
                if (requestId != chatHistoryRequestId || chatMessagesContainer !== target) return@launch
                target.removeAllViews()
                if (messages.isEmpty()) {
                    target.addView(card("Пока нет сообщений", "В этой переписке пока нет сообщений."))
                } else {
messages.forEach { message ->
                        val own = message.byBot || message.authorId == account.id
                        val sender = message.authorName ?: if (own) "Вы" else chatName
                        val rawText = message.text.ifBlank {
                            Html.fromHtml(message.html, Html.FROM_HTML_MODE_COMPACT).toString()
                                .replace(Regex("\\s+"), " ").trim()
                        }
                        val dateLabel = Regex("\\d{1,2}\\.\\d{1,2}\\.\\d{2,4}").find(rawText)?.value
                        val visibleText = rawText
                            .replace(Regex("^(?:\\d{1,2} (?:января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря)\\s*)+"), "")
                            .replace(Regex("^\\S+\\s+\\d{1,2}\\.\\d{1,2}\\.\\d{2,4}\\s+"), "")
                            .trim()
                            .ifBlank { rawText }
                        val bubble = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(14), dp(10), dp(14), dp(9))
                            background = if (own) rounded(accent, 18) else GradientDrawable().apply {
                                setColor(Color.WHITE)
                                cornerRadius = dp(18).toFloat()
                                setStroke(dp(1), cardBorder)
                            }
                        }
                        if (!own) {
                            bubble.addView(TextView(this@MainActivity).apply {
                                text = sender
                                textSize = 11f
                                setTextColor(accent)
                                setTypeface(null, Typeface.BOLD)
                            })
                        }
                        val bodyView = TextView(this@MainActivity).apply {
                            text = visibleText.ifBlank { if (message.imageLink != null) "📷 Изображение" else "Сообщение без текста" }
                            textSize = 15f
                            setTextColor(if (own) Color.WHITE else white)
                            setPadding(0, if (!own) dp(3) else 0, 0, 0)
                            setLineSpacing(dp(3).toFloat(), 1.05f)
                            setTextIsSelectable(true)
                        }
                        bubble.addView(bodyView)
                        message.imageLink?.let { rawImageUrl ->
                            val imageUrl = when {
                                rawImageUrl.startsWith("https://", ignoreCase = true) -> rawImageUrl
                                rawImageUrl.startsWith("/") -> "https://funpay.com$rawImageUrl"
                                else -> null
                            }
                            if (imageUrl != null) {
                            val messageImage = ImageView(this@MainActivity).apply {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                adjustViewBounds = true
                                maxHeight = dp(240)
                                contentDescription = "Изображение из сообщения"
                                background = rounded(Color.rgb(228, 234, 242), 12)
                                clipToOutline = true
                                setOnClickListener {
                                    runCatching {
                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(imageUrl)))
                                    }.onFailure {
                                        Toast.makeText(this@MainActivity, "Не удалось открыть изображение", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            bubble.addView(messageImage, LinearLayout.LayoutParams(-1, dp(170)).apply {
                                topMargin = dp(8)
                            })
                            messageImage.load(imageUrl) {
                                crossfade(true)
                                placeholder(rounded(Color.rgb(228, 234, 242), 12))
                                error(rounded(Color.rgb(228, 234, 242), 12))
                            }
                            }
                        }
                        dateLabel?.let { stamp ->
                            bubble.addView(TextView(this@MainActivity).apply {
                                text = stamp
                                textSize = 10f
                                setTextColor(if (own) Color.argb(195, 255, 255, 255) else Color.rgb(152, 162, 179))
                                gravity = Gravity.END
                                setPadding(0, dp(4), 0, 0)
                            })
                        }
                        bubble.setOnLongClickListener {
                            MaterialAlertDialogBuilder(this@MainActivity)
                                .setTitle("Сообщение")
                                .setItems(arrayOf("Копировать", "Ответить цитатой")) { _, choice ->
                                    if (choice == 0) {
                                        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("Сообщение FunPay", visibleText))
                                        Toast.makeText(this@MainActivity, "Текст скопирован", Toast.LENGTH_SHORT).show()
                                    } else {
                                        val input = content.findViewWithTag<EditText>("active_chat_composer")
                                        if (input != null) {
                                            val quote = visibleText.lines().joinToString("\\n") { "> $it" }
                                            input.setText("$quote\\n")
                                            input.setSelection(input.text.length)
                                            input.requestFocus()
                                        }
                                    }
                                }.show()
                            true
                        }
                        val avatar = ImageView(this@MainActivity).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            background = rounded(if (own) accent else Color.rgb(222, 229, 240), 50)
                            clipToOutline = true
                            contentDescription = "Аватар: $sender"
                            setImageDrawable(android.graphics.drawable.GradientDrawable().apply {
                                shape = android.graphics.drawable.GradientDrawable.OVAL
                                setColor(if (own) accent else Color.rgb(222, 229, 240))
                            })
                        }
                        if (!own && message.authorId > 0) loadChatAvatar(message.authorId, sender, avatar)

                        val row = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = if (own) Gravity.END else Gravity.START
                            setPadding(dp(2), dp(5), dp(2), dp(5))
                            if (own) {
                                addView(bubble, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(56) })
                                addView(avatar, LinearLayout.LayoutParams(dp(32), dp(32)).apply { leftMargin = dp(8) })
                            } else {
                                addView(avatar, LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(8) })
                                addView(bubble, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(56) })
                            }
                        }
                        target.addView(row, LinearLayout.LayoutParams(-1, -2))
                    }
                }
                statusText.text = "Переписка: $chatName • сообщений: ${messages.size}"
            } catch (error: Exception) {
                if (requestId != chatHistoryRequestId || chatMessagesContainer !== target) return@launch
                target.removeAllViews()
                target.addView(card("Не удалось загрузить переписку", error.message ?: "Проверьте соединение и сессию FunPay."))
            }
        }
    }

    private fun loadChatAvatar(userId: Int, username: String, image: ImageView) {
        val account = apiAccount ?: return
        if (!avatarRequests.add(userId)) return
        appScope.launch {
            try {
                val photo = avatarCache[userId] ?: runCatching {
                    withContext(Dispatchers.IO) { account.getUser(userId).profilePhoto }
                }.getOrNull()?.takeIf { it.isNotBlank() }?.also { avatarCache[userId] = it }
                if (!photo.isNullOrBlank() && image.isAttachedToWindow && apiAccount === account) {
                    image.load(photo) {
                        crossfade(true)
                        placeholder(android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.OVAL
                            setColor(Color.rgb(222, 229, 240))
                        })
                    }
                }
            } finally {
                avatarRequests.remove(userId)
            }
        }
    }

    private fun readCookie(name: String): String? {
        val cookies = CookieManager.getInstance().getCookie(pageUrl).orEmpty()
        return cookies.split(";")
            .firstOrNull { it.trim().startsWith("$name=") }
            ?.substringAfter("=", "")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private fun readGoldenKey(): String? =
        readCookie("golden_key")?.let(Uri::decode)?.takeIf { it.isNotBlank() }

    private fun mergeCookies(browserCookies: String, requestCookies: String?): String {
        // Preserve the full WebView session while allowing FunPayAPI-refreshed cookies to win.
        val merged = linkedMapOf<String, String>()
        (browserCookies + ";" + requestCookies.orEmpty()).split(";").forEach { item ->
            val name = item.substringBefore("=").trim()
            if (name.isNotEmpty() && "=" in item) merged[name] = item.substringAfter("=").trim()
        }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun connectApi(key: String) {
        if (connectingKey == key) return
        connectingKey = key
        lastAttemptedKey = key
        apiErrorText = null
        statusText.text = "Проверяем авторизацию FunPay…"

        // Read Android WebView state on the main thread only.
        val userAgent = if (::webView.isInitialized) webView.settings.userAgentString else null
        CookieManager.getInstance().flush()
        // Keep the complete authenticated WebView cookie jar. FunPay's runner may
        // require cookies in addition to golden_key/PHPSESSID (for example device/session cookies).
        val browserCookies = CookieManager.getInstance().getCookie(pageUrl)
            ?.takeIf { it.isNotBlank() }
        if (browserCookies.isNullOrBlank() || !browserCookies.split(";").any { it.trim().startsWith("golden_key=") }) {
            connectingKey = null
            apiErrorText = "WebView не сохранил golden_key. Выйдите из FunPay в приложении и войдите заново."
            statusText.text = "Нужно повторно войти в FunPay"
            if (currentTab == "Чаты") showTab("Чаты")
            return
        }

        getSharedPreferences("funpay_session", MODE_PRIVATE).edit()
            .putString("golden_key", key)
            .putString("cookie_header", browserCookies)
            .putString("user_agent", userAgent)
            .apply()

        appScope.launch {
            var pendingClient: HttpClient? = null
            try {
                val result = withContext(Dispatchers.IO) {
                    val client = HttpClient(OkHttp) {
                        install(HttpTimeout) {
                            connectTimeoutMillis = 20_000
                            requestTimeoutMillis = 30_000
                            socketTimeoutMillis = 30_000
                        }
                        engine {
                            config {
                                addInterceptor(Interceptor { chain ->
                                    val request = chain.request()
                                    if (request.url.host == "funpay.com" || request.url.host.endsWith(".funpay.com")) {
                                        chain.proceed(
                                            request.newBuilder()
                                                .header("Cookie", mergeCookies(browserCookies, request.header("Cookie")))
                                                .apply { userAgent?.let { header("User-Agent", it) } }
                                                .build()
                                        )
                                    } else {
                                        chain.proceed(request)
                                    }
                                })
                            }
                        }
                    }
                    pendingClient = client
                    val account = Account(
                        goldenKey = key,
                        userAgent = userAgent,
                        timeoutMillis = 30_000,
                        client = client
                    )

                    // The WebView cookie jar is the source of truth: pass the entire cookie
                    // header on every FunPay request, not just two guessed cookie names.
                    account.get(updatePhpSession = false)

                    // Authenticate against the account page only. Chat runner is a separate
                    // endpoint and must never prevent orders/profile/lots from becoming available.
                    account
                }

                pendingClient = null
                apiService?.close()
                apiAccount = result
                apiService = FunPayApiService(result)
                cachedChats = null
                connectingKey = null
                apiErrorText = null
                statusText.text = "Аккаунт подтверждён • ${result.username ?: "FunPay"}"
                startBackgroundMonitor()
                Toast.makeText(this@MainActivity, "Аккаунт FunPay подключён", Toast.LENGTH_SHORT).show()
                showTab("Чаты")
            } catch (error: Exception) {
                pendingClient?.close()
                apiService?.close()
                apiService = null
                apiAccount = null
                cachedChats = null
                connectingKey = null
                apiErrorText = cleanError(error)
                statusText.text = "Ошибка подключения • проверьте сессию"
                if (authMode) closeAuth()
                Toast.makeText(this@MainActivity, "FunPay API: ${apiErrorText?.take(180)}", Toast.LENGTH_LONG).show()
                if (currentTab == "Чаты") showTab("Чаты")
            }
        }
    }

    private fun showOrders() {
        if (apiAccount == null) {
            content.addView(card("Нет подключения", "Войди в аккаунт в разделе «Профиль», чтобы загрузить свои заказы."))
            content.addView(primaryButton("Перейти в профиль") { showTab("Профиль") })
            return
        }

        val scroll = ScrollView(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(card("Заказы", "Продажи и состояние сделок. Все действия выполняются вручную."))
        column.addView(secondaryButton("Обновить заказы") { loadOrdersFromApi() })
        ordersListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(ordersListContainer)
        scroll.addView(column)
        content.addView(scroll)
        loadOrdersFromApi()
    }

    private fun loadOrdersFromApi() {
        val account = apiAccount ?: return
        if (ordersLoading) return
        val target = ordersListContainer ?: return
        ordersLoading = true
        statusText.text = "Загружаем заказы FunPay…"
        target.removeAllViews()
        target.addView(card("Загружаем заказы…", "Получаем актуальный список продаж."))
        appScope.launch {
            try {
                // FunPay returns a continuation cursor for each page. Fetch a bounded
                // number of pages and stop if the site repeats a cursor (markup/API drift).
                val orders = (apiService ?: throw IllegalStateException("API-сервис не подключён")).execute { api ->
                    val collected = linkedMapOf<String, ru.pomidorka.funpay.OrderShortcut>()
                    val seenCursors = mutableSetOf<String>()
                    var cursor: String? = null
                    var pageCount = 0
                    do {
                        val page = api.getSells(
                            startFrom = cursor,
                            includePaid = true,
                            includeClosed = true,
                            includeRefunded = true
                        )
                        page.second.forEach { collected[it.id] = it }
                        val next = page.first
                        pageCount++
                        if (next.isNullOrBlank() || next == cursor || !seenCursors.add(next)) break
                        cursor = next
                    } while (pageCount < 25)
                    collected.values.toList()
                }
                if (ordersListContainer !== target || apiAccount !== account) return@launch
                target.removeAllViews()
                if (orders.isEmpty()) {
                    target.addView(card("Продаж пока нет", "FunPay не вернул заказы для этого аккаунта."))
                } else {
                    target.addView(card("Загружено заказов", "${orders.size} • максимум 25 страниц за обновление"))
                    val paidOrders = orders.filter { it.status == ru.pomidorka.funpay.OrderStatus.PAID }
                    val closedCount = orders.count { it.status == ru.pomidorka.funpay.OrderStatus.CLOSED }
                    val refundCount = orders.count { it.status == ru.pomidorka.funpay.OrderStatus.REFUNDED }
                    val totals = paidOrders.groupBy { it.currency }.entries.joinToString(" • ") { entry ->
                        val symbol = when (entry.key) {
                            ru.pomidorka.funpay.Currency.RUB -> "₽"
                            ru.pomidorka.funpay.Currency.USD -> "\$"
                            ru.pomidorka.funpay.Currency.EUR -> "€"
                        }
                        String.format(java.util.Locale.US, "%.2f %s", entry.value.sumOf { it.price }, symbol)
                    }.ifBlank { "—" }
                    target.addView(card("Сводка продаж", "Оплачено: ${paidOrders.size}  •  Закрыто: $closedCount  •  Возвраты: $refundCount\nСумма оплаченных: $totals"))
                    target.addView(secondaryButton("Скопировать отчёт по заказам") {
                        val report = buildString {
                            appendLine("Отчёт FunPay")
                            appendLine("Всего заказов: ${orders.size}")
                            appendLine("Оплачено: ${paidOrders.size}; закрыто: $closedCount; возвраты: $refundCount")
                            appendLine("Сумма оплаченных: $totals")
                            appendLine()
                            orders.forEach { order ->
                                appendLine("#${order.id} | ${order.status} | ${order.buyerUsername} | ${order.description} | ${order.price} ${order.currency}")
                            }
                        }
                        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Отчёт FunPay", report))
                        Toast.makeText(this@MainActivity, "Отчёт скопирован: ${orders.size} заказов", Toast.LENGTH_SHORT).show()
                    })
                    target.addView(secondaryButton("Экспортировать заказы в CSV") {
                        fun csv(value: String): String = "\"" + value.replace("\"", "\"\"").replace("\r", " ").replace("\n", " ") + "\""
                        val csvText = buildString {
                            appendLine("Номер;Статус;Покупатель;Товар;Сумма;Валюта")
                            orders.forEach { order ->
                                val state = when (order.status) {
                                    ru.pomidorka.funpay.OrderStatus.PAID -> "Оплачен"
                                    ru.pomidorka.funpay.OrderStatus.CLOSED -> "Закрыт"
                                    ru.pomidorka.funpay.OrderStatus.REFUNDED -> "Возврат"
                                }
                                appendLine(listOf(order.id, state, order.buyerUsername, order.description, order.price.toString(), order.currency.toString()).joinToString(";") { csv(it) })
                            }
                        }
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/csv"
                            putExtra(Intent.EXTRA_SUBJECT, "Заказы FunPay")
                            putExtra(Intent.EXTRA_TEXT, csvText)
                        }
                        startActivity(Intent.createChooser(share, "Экспорт заказов"))
                    })
                    val search = EditText(this@MainActivity).apply {
                        hint = "Поиск по номеру, товару или покупателю"
                        textSize = 13f
                        setTextColor(white)
                        setHintTextColor(muted)
                        setSingleLine(true)
                        background = rounded(panel, 13)
                        setPadding(dp(13), dp(10), dp(13), dp(10))
                    }
                    target.addView(search, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                    val filters = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    target.addView(filters)
                    val results = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
                    target.addView(results)
                    var selected = "Все"
                    fun render() {
                        results.removeAllViews()
                        val query = search.text.toString().trim()
                        val filtered = orders.filter { order ->
                            val statusOk = when (selected) {
                                "Оплачены" -> order.status == ru.pomidorka.funpay.OrderStatus.PAID
                                "Закрыты" -> order.status == ru.pomidorka.funpay.OrderStatus.CLOSED
                                "Возвраты" -> order.status == ru.pomidorka.funpay.OrderStatus.REFUNDED
                                else -> true
                            }
                            statusOk && (query.isBlank() || order.id.contains(query, true) || order.description.contains(query, true) || order.buyerUsername.contains(query, true))
                        }
                        if (filtered.isEmpty()) results.addView(card("Ничего не найдено", "Измени поиск или фильтр."))
                        else filtered.forEach { order ->
                            val item = orderCard("Заказ #" + order.id, order.description, order.buyerUsername, order.price.toString() + " " + order.currency, when (order.status) { ru.pomidorka.funpay.OrderStatus.PAID -> "Оплачен"; ru.pomidorka.funpay.OrderStatus.CLOSED -> "Закрыт"; ru.pomidorka.funpay.OrderStatus.REFUNDED -> "Возврат" })
                            item.setOnClickListener { showOrderDetails(order.id) }
                            results.addView(item)
                        }
                        statusText.text = "Заказы • найдено: " + filtered.size + " из " + orders.size
                    }
                    listOf("Все", "Оплачены", "Закрыты", "Возвраты").forEach { label ->
                        filters.addView(secondaryButton(label) { selected = label; render() }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(3) })
                    }
                    search.addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render() }
                        override fun afterTextChanged(s: android.text.Editable?) = Unit
                    })
                    render()
                }
            } catch (error: Exception) {
                if (ordersListContainer === target) {
                    statusText.text = "Не удалось обновить заказы"
                    target.removeAllViews()
                    target.addView(card("Ошибка загрузки заказов", error.message ?: "Проверьте соединение и сессию FunPay."))
                }
            } finally { ordersLoading = false }
        }
    }
    private fun showOrderDetails(orderId: String) {
        val account = apiAccount ?: return
        val dialog = MaterialAlertDialogBuilder(this).setTitle("Заказ #" + orderId).setMessage("Загружаем подробности…").setPositiveButton("Закрыть", null).create()
        dialog.show()
        appScope.launch {
            try {
                val order = withContext(Dispatchers.IO) { account.getOrder(orderId) }
                if (apiAccount !== account || !dialog.isShowing) return@launch
                val status = when (order.status) {
                    ru.pomidorka.funpay.OrderStatus.PAID -> "Оплачен"
                    ru.pomidorka.funpay.OrderStatus.CLOSED -> "Закрыт"
                    ru.pomidorka.funpay.OrderStatus.REFUNDED -> "Возврат"
                }
                val details = buildString {
                    append("Статус: ").append(status).append("\\n")
                    append("Покупатель: ").append(order.buyerUsername ?: "—").append("\\n")
                    append("Сумма: ").append(order.sum ?: "—").append(" ").append(order.currency).append("\\n")
                    append("Категория: ").append(order.subcategory?.fullname ?: "—").append("\\n")
                    append("Описание: ").append(order.shortDescription ?: "—")
                    order.fullDescription?.takeIf { it.isNotBlank() }?.let { append("\\n\\n").append(it) }
                    order.review?.let { review -> append("\\n\\nОтзыв: ").append(review.stars ?: "—").append("/5").append("\\n").append(review.text ?: "Без текста") }
                }
                dialog.setMessage(details)
            } catch (error: Exception) { if (dialog.isShowing) dialog.setMessage("Не удалось загрузить заказ: " + (error.message ?: "ошибка API")) }
        }
    }
    private fun showLots() {
        if (apiAccount == null) {
            content.addView(card("Нет подключения", "Войди в FunPay, чтобы управлять своими лотами."))
            content.addView(primaryButton("Перейти в профиль") { showTab("Профиль") })
            return
        }
        val scroll = ScrollView(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(card("Мои лоты", "Твои опубликованные предложения. Открой лот, чтобы перейти к редактированию."))
        column.addView(secondaryButton("Обновить лоты") { lotsListContainer?.let { loadLotsFromApi(it) } })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lotsListContainer = list
        column.addView(list)
        scroll.addView(column)
        content.addView(scroll)
        loadLotsFromApi(list)
    }

    private fun loadLotsFromApi(list: LinearLayout) {
        val account = apiAccount ?: return
        val userId = account.id ?: run {
            list.removeAllViews()
            list.addView(card("Не найден ID аккаунта", "Переподключи FunPay в разделе «Профиль»."))
            return
        }
        list.removeAllViews()
        list.addView(card("Загружаем лоты…", "Получаем предложения твоего профиля."))
        appScope.launch {
            try {
                val lots = withContext(Dispatchers.IO) { account.getUser(userId).lots.toList() }
                if (apiAccount !== account || !list.isAttachedToWindow) return@launch
                list.removeAllViews()
                if (lots.isEmpty()) {
                    list.addView(card("Лоты не найдены", "В профиле нет доступных опубликованных предложений."))
                } else {
                    lots.forEach { lot ->
                        list.addView(actionCard(
                            lot.description?.takeIf { it.isNotBlank() } ?: "Лот #" + lot.id,
                            lot.subcategory.fullname + " • " + lot.price + " ₽" + (lot.server?.let { " • " + it } ?: ""),
                            "Изменить"
                        ) { editLot(lot.id, lot.description.orEmpty(), lot.price) })
                    }
                }
                statusText.text = "Лоты загружены • всего: " + lots.size
            } catch (error: Exception) {
                if (list.isAttachedToWindow) {
                    list.removeAllViews()
                    list.addView(card("Не удалось загрузить лоты", error.message ?: "Проверь сессию FunPay."))
                }
            }
        }
    }
    private fun editLot(lotId: String, currentTitle: String, currentPrice: Double) {
        val account = apiAccount ?: return
        appScope.launch {
            try {
                val fields = withContext(Dispatchers.IO) { account.getLotFields(lotId.toInt()) }
                val form = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(4)) }
                fun input(label: String, value: String, type: Int = android.text.InputType.TYPE_CLASS_TEXT): EditText {
                    form.addView(TextView(this@MainActivity).apply { text = label; textSize = 12f; setTextColor(muted); setPadding(0, dp(7), 0, dp(3)) })
                    val edit = EditText(this@MainActivity).apply { setText(value); inputType = type; setTextColor(white); setHintTextColor(muted); background = rounded(panel, 10); setPadding(dp(10), dp(8), dp(10), dp(8)) }
                    form.addView(edit, LinearLayout.LayoutParams(-1, -2)); return edit
                }
                val title = input("Название", fields.titleRu ?: currentTitle)
                val description = input("Описание", fields.descriptionRu.orEmpty(), android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE)
                val price = input("Цена", fields.price?.toString() ?: currentPrice.toString(), android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL)
                val amount = input("Количество", fields.amount?.toString().orEmpty(), android.text.InputType.TYPE_CLASS_NUMBER)
                val active = android.widget.CheckBox(this@MainActivity).apply { text = "Лот активен"; setTextColor(white); isChecked = fields.active }
                form.addView(active)
                MaterialAlertDialogBuilder(this@MainActivity).setTitle("Редактор лота #" + lotId).setView(ScrollView(this@MainActivity).apply { addView(form) })
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Сохранить") { _, _ ->
                        val newPrice = price.text.toString().replace(",", ".").toDoubleOrNull()
                        val newAmount = amount.text.toString().toIntOrNull()
                        if (newPrice == null || newPrice < 0 || newAmount == null || newAmount < 0) { Toast.makeText(this@MainActivity, "Проверь цену и количество", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                        fields.titleRu = title.text.toString(); fields.descriptionRu = description.text.toString(); fields.price = newPrice; fields.amount = newAmount; fields.active = active.isChecked
                        appScope.launch {
                            try { withContext(Dispatchers.IO) { account.saveLot(fields) }; Toast.makeText(this@MainActivity, "Лот сохранён", Toast.LENGTH_SHORT).show(); lotsListContainer?.let { loadLotsFromApi(it) } }
                            catch (error: Exception) { Toast.makeText(this@MainActivity, error.message ?: "Ошибка сохранения", Toast.LENGTH_LONG).show() }
                        }
                    }.show()
            } catch (error: Exception) { Toast.makeText(this@MainActivity, error.message ?: "Не удалось открыть редактор", Toast.LENGTH_LONG).show() }
        }
    }
    private fun startBackgroundMonitor() {
        // Keep the live foreground listener and add a persistent WorkManager fallback.
        // Android may stop long-running dataSync services, so periodic sync catches up later.
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<FunPaySyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(
            "funpay_background_sync",
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
        val intent = Intent(this, FunPayMonitorService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
    }

    private fun showProfile() {
        val connected = apiAccount != null
        if (connected) {
            val account = apiAccount!!
            val profilePanel = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = rounded(panel, 20)
            }
            val avatar = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(Color.rgb(35, 91, 190), 50)
                clipToOutline = true
                setImageDrawable(android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(Color.rgb(35, 91, 190))
                })
                contentDescription = "Аватар аккаунта"
            }
            profilePanel.addView(avatar, LinearLayout.LayoutParams(dp(68), dp(68)))
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, 0, 0)
            }
            info.addView(TextView(this).apply {
                text = account.username ?: "Аккаунт FunPay"
                textSize = 19f
                setTextColor(white)
                setTypeface(null, Typeface.BOLD)
            })
            info.addView(TextView(this).apply {
                text = "ID ${account.id ?: "—"} • Подключено"
                textSize = 12f
                setTextColor(muted)
                setPadding(0, dp(5), 0, 0)
            })
            profilePanel.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            profilePanel.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
            content.addView(profilePanel)
            val balanceCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(15), dp(13), dp(15), dp(13))
                background = rounded(panel, 17)
            }
            balanceCard.addView(section("Баланс FunPay"))
            val balanceText = TextView(this).apply {
                text = "Загружаем баланс…"
                textSize = 13f
                setTextColor(white)
            }
            balanceCard.addView(balanceText)
            balanceCard.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
            content.addView(balanceCard)
            appScope.launch {
                val loaded = runCatching {
                    withContext(Dispatchers.IO) { account.getBalance() }
                }.recoverCatching { primary ->
                    withContext(Dispatchers.IO) {
                        val sub = account.categories.firstOrNull { it.subcategories.isNotEmpty() }?.subcategories?.firstOrNull()
                            ?: throw primary
                        val offer = account.getSubcategoryPublicLots(SubCategoryType.COMMON, sub.id).firstOrNull()
                            ?: throw primary
                        account.getBalance(offer.id.toLong())
                    }
                }
                if (apiAccount === account && currentTab == "Профиль" && balanceCard.parent === content) {
                    loaded.fold(
                        onSuccess = { balance ->
                            balanceText.text = "Доступно: ${balance.availableRub} ₽  •  Всего: ${balance.totalRub} ₽\n" +
                                "USD: ${balance.availableUsd} / ${balance.totalUsd}  •  EUR: ${balance.availableEur} / ${balance.totalEur}"
                        },
                        onFailure = { error ->
                            balanceText.text = "Баланс временно недоступен (${cleanError(error)}). Обнови вкладку позже."
                        }
                    )
                }
            }
            val id = account.id
            if (id != null) {
                appScope.launch {
                    try {
                        val profile = withContext(Dispatchers.IO) { account.getUser(id) }
                        if (apiAccount !== account || currentTab != "Профиль" || settingsMode || authMode) return@launch
                        info.addView(TextView(this@MainActivity).apply {
                            text = (if (profile.online) "● В сети" else "○ Не в сети") + "  •  Объявлений: ${profile.lots.size}" + if (profile.banned) "  •  Ограничен" else ""
                            textSize = 11f
                            setTextColor(if (profile.online) Color.rgb(85, 205, 143) else muted)
                            setPadding(0, dp(5), 0, 0)
                        })
                        profile.profilePhoto?.takeIf { it.isNotBlank() }?.let { photo ->
                            if (apiAccount === account && currentTab == "Профиль" && !settingsMode && !authMode) {
                                avatar.load(photo) { crossfade(true) }
                            }
                        }
                        if (currentTab == "Профиль" && !settingsMode && !authMode && profilePanel.parent === content) {
                            info.addView(TextView(this@MainActivity).apply {
                                text = "Продаж: ${account.activeSales}  •  Покупок: ${account.activePurchases}"
                                textSize = 11f
                                setTextColor(muted)
                                setPadding(0, dp(5), 0, 0)
                            })
                            val reviewsPanel = LinearLayout(this@MainActivity).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(section("Последние отзывы"))
                                addView(card("Загружаем отзывы…", "Получаем отзывы из последних заказов."))
                            }
                            content.addView(reviewsPanel, content.indexOfChild(profilePanel) + 1)
                            appScope.launch {
                                val reviews = withContext(Dispatchers.IO) {
                                    runCatching {
                                        account.getSells(includePaid = true, includeClosed = true, includeRefunded = true)
                                            .second.take(8).mapNotNull { sale ->
                                                runCatching { account.getOrder(sale.id).review }.getOrNull()
                                            }.filterNotNull().take(5)
                                    }.getOrDefault(emptyList())
                                }
                                if (apiAccount !== account || currentTab != "Профиль" || reviewsPanel.parent !== content) return@launch
                                reviewsPanel.removeAllViews()
                                reviewsPanel.addView(section("Последние отзывы"))
                                if (reviews.isEmpty()) {
                                    reviewsPanel.addView(card("Отзывы не найдены", "В последних заказах нет доступных отзывов."))
                                } else {
                                    reviews.forEach { review ->
                                        val body = listOfNotNull(
                                            review.text?.takeIf { it.isNotBlank() },
                                            review.reply?.takeIf { it.isNotBlank() }?.let { "Ответ продавца: $it" }
                                        ).joinToString("\\n\\n").ifBlank { "Текст отзыва отсутствует" }
                                        reviewsPanel.addView(card(
                                            "${"★".repeat((review.stars ?: 0).coerceIn(0, 5))}  ${review.authorUsername.ifBlank { "Покупатель" }}",
                                            body
                                        ))
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {
                        info.addView(TextView(this@MainActivity).apply {
                            text = "Не удалось загрузить данные профиля"
                            textSize = 11f
                            setTextColor(muted)
                            setPadding(0, dp(5), 0, 0)
                        })
                    }
                }
            }
        } else {
            content.addView(card(
                "Аккаунт FunPay",
                apiErrorText?.let { "Ошибка подключения: $it" } ?: "Войди в FunPay, чтобы открыть чаты и заказы."
            ))
        }
        if (!connected) {
            content.addView(primaryButton("Войти через FunPay") { openWeb(pageUrl) }.apply {
                textSize = 15f
                setPadding(dp(18), dp(16), dp(18), dp(16))
            })
            content.addView(actionCard("Ввести ключ вручную", "Подключение по golden_key", "Ключ") { showKeyDialog() })
            if (readGoldenKey() != null) {
                content.addView(actionCard("Повторить подключение", "Проверить сохранённую сессию", "Повторить") {
                    lastAttemptedKey = null
                    readGoldenKey()?.let { connectApi(it) }
                })
            }
        } else {
            content.addView(primaryButton("Добавить аккаунт") { openWeb(pageUrl) }.apply {
                textSize = 15f
                setPadding(dp(18), dp(16), dp(18), dp(16))
            })
            content.addView(actionCard("Управление аккаунтом", "Сменить аккаунт или подключить ключ", "Открыть") { showSettings() })
        }
        content.addView(actionCard("Настройки", "Параметры приложения и аккаунта", "⚙") { showSettings() })
        content.addView(TextView(this).apply {
            text = "FUNPAY CLIENT  •  1.7.5"
            setTextColor(muted)
            textSize = 12f
            setPadding(dp(4), dp(18), dp(4), 0)
        })
    }

    private fun showSettings() {
        authMode = false
        settingsMode = true
        content.removeAllViews()
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        top.addView(secondaryButton("‹ Назад") {
            settingsMode = false
            showTab("Профиль")
        })
        top.addView(TextView(this).apply {
            text = "Настройки"
            textSize = 21f
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(14), 0, 0, 0)
        })
        content.addView(top)
        content.addView(card("Аккаунт", apiAccount?.username?.let { "Подключён: $it" } ?: "Аккаунт не подключён"))
        content.addView(actionCard("Войти через FunPay", "Открыть официальный сайт для авторизации", "Войти") { openWeb(pageUrl) })
        content.addView(actionCard("Подключить по ключу", "Ввести golden_key вручную", "Ключ") { showKeyDialog() })
        content.addView(actionCard("Переподключить API", "Заново проверить текущую сессию", "↻") {
            lastAttemptedKey = null
            readGoldenKey()?.let { connectApi(it) } ?: Toast.makeText(this, "Сначала войдите через FunPay", Toast.LENGTH_SHORT).show()
        })
        content.addView(actionCard("Выйти из аккаунта", "Удалить cookies FunPay с этого устройства", "Выйти") { confirmClearSession() })
        content.addView(card("Фоновый режим", "Мониторинг новых сообщений и заказов работает через системное уведомление, пока Android разрешает фоновую службу."))
        content.addView(card("О приложении", "FunPay Client 1.7.5 • Чаты, заказы, лоты, профиль, избранные диалоги и шаблоны сообщений. Автоответов нет."))
    }

    private fun openWeb(url: String) {
        settingsMode = false
        authMode = true
        chatListContainer = null
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.setBackgroundColor(Color.WHITE)

        authRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            fitsSystemWindows = true
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = rounded(panel, 0)
        }
        toolbar.addView(secondaryButton("‹") { closeAuth() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        toolbar.addView(TextView(this).apply {
            text = "Добавление аккаунта"
            textSize = 17f
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(secondaryButton("Закрыть") { closeAuth() })
        authRoot.addView(toolbar)

        authStatusText = TextView(this).apply {
            text = "Войдите в свой аккаунт на официальном сайте FunPay"
            textSize = 12f
            setTextColor(muted)
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        authRoot.addView(authStatusText)

        val webFrame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(1), dp(1), dp(1), dp(1))
            background = rounded(Color.WHITE, 16)
            clipToOutline = true
        }
        webFrame.addView(webView, LinearLayout.LayoutParams(-1, -1))
        authRoot.addView(webFrame, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            setMargins(dp(10), dp(2), dp(10), dp(10))
        })
        setContentView(authRoot)
        webView.loadUrl(url)
    }

    private fun closeAuth() {
        authMode = false
        (webView.parent as? ViewGroup)?.removeView(webView)
        setContentView(root)
        showTab("Профиль")
    }

    private fun section(title: String): View {
        return TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(4), dp(18), dp(4), dp(10))
        }
    }

    private fun orderCard(number: String, description: String, buyer: String, amount: String, state: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = rounded(panel, 17)
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply { text = number; textSize = 15f; setTextColor(white); setTypeface(null, Typeface.BOLD) }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(TextView(this).apply {
            text = state; textSize = 10f; setTextColor(accent)
            setPadding(dp(8), dp(5), dp(8), dp(5)); background = rounded(Color.rgb(226, 236, 255), 8)
        })
        box.addView(top)
        box.addView(TextView(this).apply { text = description; textSize = 13f; setTextColor(white); setPadding(0, dp(10), 0, dp(9)) })
        box.addView(TextView(this).apply { text = "ПОКУПАТЕЛЬ  $buyer"; textSize = 11f; setTextColor(muted) })
        box.addView(TextView(this).apply { text = amount; textSize = 19f; setTextColor(white); setTypeface(null, Typeface.BOLD); setPadding(0, dp(10), 0, dp(10)) })
        box.addView(secondaryButton("Скопировать данные") {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Заказ FunPay", "$number\n$description\nПокупатель: $buyer\nСумма: $amount\nСтатус: $state"))
            Toast.makeText(this, "Данные заказа скопированы", Toast.LENGTH_SHORT).show()
        })
        box.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        return box
    }

    private fun card(title: String, description: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = rounded(panel, 18)
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 17f
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
        })
        box.addView(TextView(this).apply {
            text = description
            textSize = 13f
            setTextColor(muted)
            setPadding(0, dp(7), 0, 0)
        })
        box.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        return box
    }

    private fun actionCard(title: String, description: String, action: String, click: () -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(13), dp(13), dp(13))
            background = rounded(panel, 17)
            setOnClickListener { click() }
            isClickable = true
        }
        val avatar = TextView(this).apply {
            text = title.firstOrNull()?.uppercaseChar()?.toString() ?: "•"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            background = rounded(accent, 15)
        }
        box.addView(avatar, LinearLayout.LayoutParams(dp(44), dp(44)))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
        })
        texts.addView(TextView(this).apply {
            text = description
            textSize = 11f
            setTextColor(muted)
            setPadding(0, dp(4), 0, 0)
            maxLines = 2
        })
        box.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(TextView(this).apply {
            text = "›"
            textSize = 25f
            setTextColor(accent)
            gravity = Gravity.CENTER
        })
        box.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) }
        return box
    }

    private fun primaryButton(label: String, click: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = rounded(accent, 12)
        isClickable = true
        setOnClickListener { click() }
    }

    private fun secondaryButton(label: String, click: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(white)
        setTypeface(null, Typeface.BOLD)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = rounded(Color.rgb(233, 238, 246), 12)
        isClickable = true
        setOnClickListener { click() }
    }

    private fun showControl() {
        val scroll = ScrollView(this)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(column)
        content.addView(scroll)

        column.addView(card("Управление", "Автоподнятие, автоответчик, приветствия и автовыдача — по мотивам FunPay Tools. Всё работает в фоне через сервис мониторинга: держи приложение активным и в настройках телефона отключи оптимизацию батареи для FunPay Client."))
        column.addView(section("Автоподнятие лотов"))
        column.addView(settingSwitch("Автоподнятие по таймеру", "Периодически поднимать лоты в выбранных категориях", "raise"))
        column.addView(settingEditor("ID категорий (игр) через запятую", "Например: 999, 30, 443", "raise_categories", multiline = false))
        column.addView(settingEditor("Интервал, минут", "По умолчанию 20", "raise_interval_min", multiline = false, numeric = true))
        column.addView(automationInfoCard("Последний запуск поднятия", "last_raise"))
        column.addView(section("Автоответчик"))
        column.addView(settingSwitch("Автоответ по триггерам", "Отвечать автоматически, если в сообщении есть ключевое слово", "auto_reply"))
        column.addView(settingEditor(
            "Триггеры и ответы",
            "По строке на правило: слово=ответ\nПример: сколько=Отвечу в течение 5 минут!\nПеременные: \$username, \$date",
            "triggers"
        ))
        column.addView(section("Приветствие"))
        column.addView(settingSwitch("Приветственное сообщение", "Отвечать покупателю, который написал впервые. Кулдаун — на каждый диалог", "greeting"))
        column.addView(settingEditor("Текст приветствия", "Привет! Уже смотрю твой заказ — отвечу в течение пары минут.", "greeting_text"))
        column.addView(settingEditor("Кулдаун приветствия, часов", "По умолчанию 24", "greeting_hours", multiline = false, numeric = true))
        column.addView(section("Автовыдача"))
        column.addView(settingSwitch("Сообщение после оплаты", "Когда заказ оплачен — отправлять текст выдачи покупателю в чат", "delivery"))
        column.addView(settingEditor("Текст выдачи после оплаты", "Оплата получена! Отправляю товар — проверь сообщения.\nПеременные: \$username, \$order", "delivery_text"))
        column.addView(section("Фон"))
        column.addView(card("Работа в фоне", "Автоподнятие и автоответы крутятся в службе мониторинга сообщений. Система может её усыпить: Xiaomi, Samsung и Huawei попроси разрешить фоновый запуск для FunPay Client."))
    }

    private fun settingSwitch(title: String, subtitle: String, prefKey: String): View {
        val prefs = getSharedPreferences("funpay_automation", MODE_PRIVATE)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(8), dp(10))
            background = rounded(panel, 17)
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        texts.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
        })
        texts.addView(TextView(this).apply {
            text = subtitle
            textSize = 11f
            setTextColor(muted)
            setPadding(0, dp(3), 0, 0)
        })
        val toggle = android.widget.Switch(this).apply {
            isChecked = prefs.getBoolean(prefKey, false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(prefKey, checked).apply()
            }
        }
        row.addView(texts)
        row.addView(toggle, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        row.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        return row
    }

    private fun settingEditor(title: String, hint: String, prefKey: String, multiline: Boolean = true, numeric: Boolean = false): View {
        val prefs = getSharedPreferences("funpay_automation", MODE_PRIVATE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = rounded(panel, 17)
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(white)
            setTypeface(null, Typeface.BOLD)
        })
        val input = EditText(this).apply {
            this.hint = hint
            setText(prefs.getString(prefKey, "").orEmpty())
            textSize = 13f
            setTextColor(white)
            setHintTextColor(muted)
            if (numeric) {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setSingleLine(true)
            } else if (multiline) {
                minLines = 3
                gravity = Gravity.TOP or Gravity.START
            }
            background = rounded(Color.rgb(240, 243, 248), 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
        box.addView(secondaryButton("Сохранить") {
            prefs.edit().putString(prefKey, input.text.toString()).apply()
            Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
        box.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        return box
    }

    private fun automationInfoCard(title: String, prefKey: String): View {
        val prefs = getSharedPreferences("funpay_automation", MODE_PRIVATE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(Color.rgb(226, 233, 246), 17)
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 12f
            setTextColor(muted)
            setTypeface(null, Typeface.BOLD)
        })
        box.addView(TextView(this).apply {
            text = prefs.getString(prefKey, "").orEmpty().ifBlank { "Ещё не запускалось" }
            textSize = 13f
            setTextColor(white)
            setPadding(0, dp(5), 0, 0)
        })
        box.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        return box
    }

    private fun cleanError(error: Throwable?, max: Int = 140): String {
        val raw = error?.message ?: return "ошибка API"
        val clean = Regex("<[^>]*>|\\s+").replace(raw, " ").trim()
        return if (clean.length > max) clean.take(max) + "…" else clean.ifBlank { "ошибка API" }
    }

    private fun showKeyDialog() {
        val input = EditText(this).apply {
            hint = "Значение golden_key"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Добавить golden_key")
            .setMessage("Ключ будет сохранён как cookie funpay.com на этом устройстве.")
            .setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Применить") { _, _ ->
                val key = input.text.toString().trim()
                if (!SessionKeyValidator.isValid(key)) {
                    Toast.makeText(this, "Проверьте значение ключа", Toast.LENGTH_SHORT).show()
                } else {
                    CookieManager.getInstance().setCookie(pageUrl, "golden_key=$key; Path=/; Secure; SameSite=Lax") {
                        CookieManager.getInstance().flush()
                        statusText.text = "Cookie добавлена. Проверяем API…"
                        Toast.makeText(this, "Ключ сохранён в WebView-сессии", Toast.LENGTH_SHORT).show()
                        connectApi(key)
                    }
                }
            }.show()
    }

    private fun confirmClearSession() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Очистить сессию?")
            .setMessage("Придётся войти в FunPay заново.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Очистить") { _, _ ->
                CookieManager.getInstance().removeAllCookies {
                    CookieManager.getInstance().flush()
                    stopService(Intent(this, FunPayMonitorService::class.java))
                    WorkManager.getInstance(applicationContext).cancelUniqueWork("funpay_background_sync")
                    getSharedPreferences("funpay_session", MODE_PRIVATE).edit().clear().apply()
                    apiService?.close()
                    apiService = null
                    apiAccount = null
                    cachedChats = null
                    connectingKey = null
                    lastAttemptedKey = null
                    apiErrorText = null
                    chatListContainer = null
                    statusText.text = "Сессия очищена"
                    Toast.makeText(this, "Cookies удалены", Toast.LENGTH_SHORT).show()
                    showTab("Профиль")
                }
            }.show()
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        if (authMode) {
            if (::webView.isInitialized && webView.canGoBack()) webView.goBack()
            else closeAuth()
        } else if (settingsMode) {
            settingsMode = false
            showTab("Профиль")
        } else if (currentTab != "Чаты") showTab("Чаты")
        else super.onBackPressed()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::webView.isInitialized) webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        apiService?.close()
        apiService = null
        apiAccount = null
        if (::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        appScope.cancel()
        super.onDestroy()
    }
}