package ai.claude.webview

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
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
 *  - دعم النوافذ المنبثقة (window.open) التي يستخدمها تدفق تسجيل الدخول،
 *    مع نقل نتيجة المصادقة إلى النافذة الرئيسية حتى تُفتح صفحة الشات.
 *  - إعادة تحميل الصفحة الرئيسية بعد إغلاق نافذة المصادقة لتقرأ جلسة الكوكيز.
 *  - User-Agent حقيقي (Chrome Mobile) بدون أي بصمة WebView.
 *  - فتح mailto/tel/intent في التطبيقات المناسبة بدل تجاهلها.
 *  - دعم رفع الملفات (مرفقات الشات) عبر منتقي ملفات النظام.
 */
class MainActivity : Activity() {

    private lateinit var webView: WebView
    private var popupDialog: AlertDialog? = null
    private var popupView: WebView? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val mobileUa: String by lazy {
        "Mozilla/5.0 (Linux; Android " + Build.VERSION.RELEASE + "; " + Build.MODEL + ") " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36"
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        webView.setBackgroundColor(Color.WHITE)
        configure(webView)
        webView.webViewClient = mainClient()
        webView.webChromeClient = chromeClient()
        webView.setDownloadListener { url, _, _, _, _ -> openExternally(Uri.parse(url)) }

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
            CookieManager.getInstance().setAcceptThirdPartyCookies(child, true)
            child.webViewClient = popupClient()
            child.webChromeClient = object : WebChromeClient() {
                override fun onCloseWindow(window: WebView) {
                    dismissPopup()
                    webView.reload()
                }
            }

            val container = FrameLayout(this@MainActivity)
            container.addView(
                child,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )

            val dialog = AlertDialog.Builder(this@MainActivity).setView(container).create()
            dialog.setOnDismissListener {
                popupDialog = null
                popupView = null
            }
            popupDialog = dialog
            popupView = child
            dialog.show()

            (resultMsg.obj as WebView.WebViewTransport).webView = child
            resultMsg.sendToTarget()
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            request.grant(request.resources)
        }

        override fun onShowFileChooser(
            webView: WebView,
            callback: ValueCallback<Array<Uri>>,
            params: FileChooserParams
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
            // اكتملت المصادقة وعاد التحويل إلى claude.ai/anthropic: انقلها للرئيسية
            if (host.endsWith("claude.ai") || host.endsWith("anthropic.com")) {
                dismissPopup()
                webView.loadUrl(url)
            }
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

    private fun dismissPopup() {
        val dialog = popupDialog ?: return
        popupDialog = null
        popupView = null
        runCatching { dialog.dismiss() }
    }

    // ---------------------------------------------------------- مساعدات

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
        if (popupDialog != null) {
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
