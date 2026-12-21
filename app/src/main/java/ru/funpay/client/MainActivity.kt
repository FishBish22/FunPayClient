package ru.funpay.client

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var status: TextView

    private val homeUrl = "https://funpay.com/"
    private val chatsUrl = "https://funpay.com/chat/"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(17, 20, 27))
        }

        val header = TextView(this).apply {
            text = "FunPay Client"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(20, 18, 20, 12)
        }
        root.addView(header)

        status = TextView(this).apply {
            text = "Войдите в FunPay, чтобы открыть диалоги."
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(20, 4, 20, 12)
        }
        root.addView(status)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(12, 4, 12, 10)
        }

        actions.addView(makeButton("Войти", homeUrl), weightedParams())
        actions.addView(makeButton("Диалоги", chatsUrl), weightedParams())
        actions.addView(Button(this).apply {
            text = "Ключ"
            setOnClickListener { showKeyDialog() }
        }, weightedParams())
        root.addView(actions)

        webView = WebView(this)
        webView.setBackgroundColor(Color.WHITE)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.loadsImagesAutomatically = true
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = false
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val cookies = CookieManager.getInstance().getCookie(homeUrl).orEmpty()
                val hasKey = cookies.split(";").any { it.trim().startsWith("golden_key=") }
                status.text = when {
                    url?.contains("/chat") == true -> "Страница диалогов FunPay открыта."
                    hasKey -> "Сессия FunPay обнаружена. Можно открыть диалоги."
                    else -> "Откройте FunPay и войдите в свой аккаунт."
                }
            }
        }
        webView.webChromeClient = WebChromeClient()
        CookieManager.getInstance().setAcceptCookie(true)

        root.addView(webView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)

        if (savedInstanceState == null) webView.loadUrl(homeUrl)
    }

    private fun weightedParams() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun makeButton(label: String, url: String) = Button(this).apply {
        text = label
        setOnClickListener { webView.loadUrl(url) }
    }

    private fun showKeyDialog() {
        val input = EditText(this).apply {
            hint = "Вставьте значение golden_key"
            singleLine = true
            setPadding(24, 16, 24, 16)
        }
        AlertDialog.Builder(this)
            .setTitle("Добавить golden_key")
            .setMessage("Ключ будет добавлен как cookie для funpay.com в локальную WebView-сессию. Для полноценного входа также может потребоваться активная сессия сайта.")
            .setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Применить") { _, _ ->
                val key = input.text.toString().trim()
                if (key.isNotEmpty() && !key.contains(";") && !key.contains("\n")) {
                    CookieManager.getInstance().setCookie(
                        homeUrl,
                        "golden_key=$key; Path=/; Secure; SameSite=Lax"
                    ) {
                        CookieManager.getInstance().flush()
                        status.text = "Ключ добавлен в cookie. Обновите страницу или откройте диалоги."
                    }
                } else {
                    status.text = "Ключ пустой или содержит недопустимые символы."
                }
            }
            .show()
    }

    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack()
        else super.onBackPressed()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::webView.isInitialized) webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }
}
