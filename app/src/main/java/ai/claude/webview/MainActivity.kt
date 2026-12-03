package ai.claude.webview

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

/**
 * غلاف Android لموقع claude.ai.
 *
 * إصلاحات هذا الإصدار:
 *  - نافذة تسجيل الدخول لم تعد داخل AlertDialog: النافذة المنبثقة تُعرض داخل
 *    شجرة عرض النشاط نفسها (طبقة FrameLayout)، لأن AlertDialog يمنع WebView من
 *    استلام التركيز فلا تظهر لوحة المفاتيح ويصبح حقل الإيميل غير قابل للكتابة.
 *  - طلب التركيز وإظهار الـ IME صريحاً بعد إضافة النافذة.
 *  - نقل نتيجة المصادقة إلى النافذة الرئيسية فقط عندما تكون الصفحة صفحة
 *    تطبيق حقيقية (وليست login/oauth/signin) حتى لا تُغلق نافذة الدخول نفسها.
 *  - User-Agent حقيقي (Chrome Mobile) بدون بصمة WebView.
 *  - دعم رفع الملفات، وفتح mailto/tel/intent في التطبيقات المناسبة.
 */
class MainActivity : Activity() {

    private lateinit var webView: WebView
    private var popupHost: FrameLayout? = null
    private var popupView: WebView? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val mobileUa: String by lazy {
        "Mozilla/5.0 (Linux; Android " + Build.VERSION.RELEASE + "; " + Build.MODEL + ") " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36"
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // يضمن أن أي حقل إدخال في WebView يدفع المحتوى بدل تغطيته
        window.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
        )

        webView = WebView(this)
        webView.setBackgroundColor(Color.WHITE)
        configure(webView)
        webView.webViewClient = mainClient()
        webView.webChromeClient = chromeClient()
        webView.setDownloadListener { url, _, _, _, _ -> openExternally(Uri.parse(url)) }

        // التركيز شرط أساسي لعمل لوحة المفاتيح
        webView.isFocusable = true
        webView.isFocusableInTouchMode = true
        webView.requestFocus()
        webView.setOnTouchListener { v, event ->
            if (!v.hasFocus()) v.requestFocus()
            false
        }

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        setContentView(webView)

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            webView.loadUrl(START_URL)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(w: WebView) {
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = false
            displayZoomControls = false
            allowContentAccess = true
            userAgentString = mobileUa
        }
        w.isFocusable = true
        w.isFocusableInTouchMode = true
    }

    // -------------------------------------------------- النافذة الرئيسية

    private fun mainClient(): WebViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            handleUri(request.url)

        @Suppress("DEPRECATION")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
            handleUri(Uri.parse(url))

        override fun onPageFinished(view: WebView, url: String?) {
            super.onPageFinished(view, url)
            CookieManager.getInstance().flush()
        }
    }

    private fun handleUri(uri: Uri): Boolean {
        val scheme = uri.scheme ?: return false
        if (scheme == "http" || scheme == "https") return false
        openExternally(uri)
        return true
    }

    // ------------------------------------------------ نوافذ الدخول المنبثقة

    private fun chromeClient(): WebChromeClient = object : WebChromeClient() {

        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message
        ): Boolean {
            val child = WebView(this@MainActivity)
            configure(child)
            child.setBackgroundColor(Color.WHITE)
            CookieManager.getInstance().setAcceptThirdPartyCookies(child, true)
            child.webViewClient = popupClient()
            child.webChromeClient = object : WebChromeClient() {
                override fun onCloseWindow(window: WebView) {
                    dismissPopup()
                    webView.reload()
                }

                override fun onPermissionRequest(request: PermissionRequest) {
                    request.grant(request.resources)
                }

                override fun onShowFileChooser(
                    wv: WebView?,
                    callback: ValueCallback<Array<Uri>>,
                    params: FileChooserParams
                ): Boolean = startFileChooser(callback, params)
            }

            showPopup(child)

            (resultMsg.obj as WebView.WebViewTransport).webView = child
            resultMsg.sendToTarget()
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            request.grant(request.resources)
        }

        override fun onShowFileChooser(
            webView: WebView?,
            callback: ValueCallback<Array<Uri>>,
            params: FileChooserParams
        ): Boolean = startFileChooser(callback, params)
    }

    /**
     * يعرض نافذة الدخول كطبقة View فوق محتوى النشاط (بدون Dialog) حتى تعمل
     * لوحة المفاتيح. النافذة قابلة للتركيز وتطلب الـ IME صريحاً.
     */
    private fun showPopup(child: WebView) {
        dismissPopup()

        val host = FrameLayout(this)
        host.setBackgroundColor(Color.WHITE)
        host.isFocusable = true
        host.isFocusableInTouchMode = true
        host.addView(
            child,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val root = findViewById<View>(android.R.id.content) as ViewGroup
        root.addView(
            host,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        popupHost = host
        popupView = child

        child.requestFocus()
        child.post {
            child.requestFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(child, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun popupClient(): WebViewClient = object : WebViewClient() {

        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean =
            handlePopupUri(request.url)

        @Suppress("DEPRECATION")
        override fun shouldOverrideUrlLoading(v: WebView, url: String): Boolean =
            handlePopupUri(Uri.parse(url))

        override fun onPageFinished(v: WebView, url: String?) {
            super.onPageFinished(v, url)
            CookieManager.getInstance().flush()
            if (url == null) return
            val host = Uri.parse(url).host ?: return
            if (!isClaudeHost(host)) return
            // لا تُغلق نافذة الدخول أثناء صفحات المصادقة نفسها
            if (isAuthUrl(url)) return
            // اكتملت المصادقة ووصلنا إلى صفحة التطبيق: انقلها للرئيسية
            dismissPopup()
            webView.loadUrl(url)
        }
    }

    private fun handlePopupUri(uri: Uri): Boolean {
        val scheme = uri.scheme ?: return false
        if (scheme != "http" && scheme != "https") {
            openExternally(uri)
            return true
        }
        return false
    }

    private fun isClaudeHost(host: String): Boolean =
        host == "claude.ai" || host.endsWith(".claude.ai") ||
            host == "anthropic.com" || host.endsWith(".anthropic.com")

    private fun isAuthUrl(url: String): Boolean {
        val uri = Uri.parse(url)
        val host = (uri.host ?: "").lowercase()
        val path = (uri.path ?: "").lowercase()

        if (host.contains("accounts.google.com")) return true
        if (host.contains("appleid.apple.com")) return true
        if (host.contains("login.microsoftonline.com")) return true
        if (host.contains("auth0.com")) return true

        val authSegments = listOf(
            "login", "signin", "sign-in", "sign_in", "auth", "oauth",
            "magic-link", "magic_link", "verify", "verification", "callback",
            "sso", "password", "reset"
        )
        for (seg in authSegments) {
            if (path == "/$seg" || path.startsWith("/$seg/") || path.contains("/$seg/")) return true
        }
        return false
    }

    private fun dismissPopup() {
        val host = popupHost ?: return
        popupHost = null
        val child = popupView
        popupView = null
        runCatching {
            val parent = host.parent as? ViewGroup
            parent?.removeView(host)
        }
        child?.let {
            runCatching { it.loadUrl("about:blank") }
        }
    }

    // ---------------------------------------------------------- مساعدات

    private fun startFileChooser(
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams
    ): Boolean {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = callback
        return try {
            startActivityForResult(params.createIntent(), REQ_FILE)
            true
        } catch (e: ActivityNotFoundException) {
            filePathCallback = null
            false
        }
    }

    private fun openExternally(uri: Uri) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    // ---------------------------------------------------------- دورة الحياة

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (this::webView.isInitialized) webView.saveState(outState)
    }

    @Deprecated("Deprecated in API 33, kept for minSdk 24")
    override fun onBackPressed() {
        if (popupHost != null) {
            dismissPopup()
            webView.reload()
            return
        }
        if (this::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    @Deprecated("Deprecated in API 33, kept for minSdk 24")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_FILE) {
            val callback = filePathCallback
            filePathCallback = null
            if (callback != null) {
                var result: Array<Uri>? = null
                if (resultCode == RESULT_OK && data != null) {
                    result = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
                }
                callback.onReceiveValue(result)
            }
            return
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onResume() {
        super.onResume()
        if (this::webView.isInitialized) webView.onResume()
    }

    override fun onPause() {
        if (this::webView.isInitialized) {
            CookieManager.getInstance().flush()
            webView.onPause()
        }
        super.onPause()
    }

    override fun onDestroy() {
        dismissPopup()
        if (this::webView.isInitialized) {
            webView.loadUrl("about:blank")
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val START_URL = "https://claude.ai/"
        private const val REQ_FILE = 1001
    }
}
