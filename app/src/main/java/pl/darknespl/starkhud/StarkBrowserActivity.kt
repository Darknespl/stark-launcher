package pl.darknespl.starkhud

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

/**
 * A real, minimal browser so Stark HUD can honestly hold Android's browser
 * role. It deliberately has no account sync, extensions or password manager;
 * those remain reasons to keep a full browser installed.
 */
class StarkBrowserActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var address: EditText
    private lateinit var progressBar: ProgressBar

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        val prefs = Prefs(this)
        Holo.apply(prefs.theme)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Holo.BG)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(navButton("‹", "Wstecz") { if (web.canGoBack()) web.goBack() })
        head.addView(navButton("›", "Dalej") { if (web.canGoForward()) web.goForward() })
        head.addView(navButton("↻", "Odśwież") { web.reload() })
        address = EditText(this).apply {
            hint = "Adres albo wyszukiwanie"
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            setTextColor(Holo.WHITE)
            setHintTextColor(Holo.SOFT)
            background = Holo.frame(this@StarkBrowserActivity, 0x10)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnEditorActionListener { _, actionId, event ->
                val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (actionId == EditorInfo.IME_ACTION_GO || enter) {
                    loadAddress(text.toString())
                    true
                } else false
            }
        }
        head.addView(address, LinearLayout.LayoutParams(0, Holo.WRAP, 1f).apply {
            marginStart = dp(6)
            marginEnd = dp(6)
        })
        head.addView(navButton("⌂", "Stark HUD") {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        })
        root.addView(head)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = android.view.View.GONE
        }
        root.addView(progressBar, LinearLayout.LayoutParams(Holo.MATCH, dp(3)).apply { topMargin = dp(6) })

        web = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(Holo.MATCH, 0, 1f).apply { topMargin = dp(8) }
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.mediaPlaybackRequiresUserGesture = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.userAgentString = settings.userAgentString + " StarkHUD"
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url
                    return when (uri.scheme?.lowercase()) {
                        "http", "https" -> false
                        else -> {
                            try {
                                startActivity(Intent(Intent.ACTION_VIEW, uri))
                            } catch (_: Exception) {
                                Toast.makeText(this@StarkBrowserActivity, "Brak aplikacji dla tego linku", Toast.LENGTH_SHORT).show()
                            }
                            true
                        }
                    }
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    address.setText(url)
                    address.setSelection(address.text.length)
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    this@StarkBrowserActivity.progressBar.progress = newProgress
                    this@StarkBrowserActivity.progressBar.visibility = if (newProgress in 1..99) android.view.View.VISIBLE else android.view.View.GONE
                }
            }
        }
        root.addView(web)
        root.addView(Holo.label(this, "PRZEGLĄDARKA STARKA  //  bez synchronizacji kont i menedżera haseł", 10f, Holo.SOFT).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        setContentView(root)

        val initial = intent?.dataString
            ?: intent?.getStringExtra(Intent.EXTRA_TEXT)
            ?: "https://www.google.com"
        loadAddress(initial)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        val target = intent?.dataString ?: intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (!target.isNullOrBlank()) loadAddress(target)
    }

    private fun navButton(text: String, description: String, action: () -> Unit): TextView =
        Holo.label(this, text, 20f, Holo.CYAN, Fonts.display).apply {
            gravity = Gravity.CENTER
            contentDescription = description
            background = Holo.frame(this@StarkBrowserActivity, 0x10)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { action() }
        }

    private fun loadAddress(input: String) {
        val url = TylkoStarkLogic.browserUrl(input)
        if (url == null) {
            Toast.makeText(this, "Nieprawidłowy adres", Toast.LENGTH_SHORT).show()
            return
        }
        address.setText(url)
        web.loadUrl(url)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack()
        else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::web.isInitialized) {
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }

    companion object {
        fun open(ctx: android.content.Context, url: String) {
            ctx.startActivity(
                Intent(ctx, StarkBrowserActivity::class.java)
                    .setData(Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
