package app.multica.shell

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.os.Process
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream

internal fun Context.toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("shell", MODE_PRIVATE) }
    private val authStore by lazy { BasicAuthStore(this) }
    private var address: ServerAddress? = null
    private var web: WebView? = null
    private lateinit var content: FrameLayout
    private lateinit var webFrame: FrameLayout
    private lateinit var progress: ProgressBar
    private lateinit var heading: TextView
    private lateinit var settings: Button
    private lateinit var uploads: Uploads
    private lateinit var downloads: Downloads
    private var panel: View? = null
    private var error: View? = null
    private var authDialog: AlertDialog? = null
    private var authHandler: HttpAuthHandler? = null
    private val tried = mutableSetOf<String>()
    private var activeAuth: Pair<String, BasicCredentials>? = null
    private var clearPending = false
    private var retryUrl: String? = null
    private var loadingMainPage = false
    private var pageProbeTimeout: Runnable? = null
    private var navigationDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        address = prefs.getString("server", null)?.let(ServerAddress::parse)
        uploads = Uploads(this) { canUsePage() }
        downloads = Downloads(this, ::openBrowser)
        val spinner = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(TEAL)
            visibility = View.INVISIBLE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        progress = spinner
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(8), 0)
            setBackgroundColor(SURFACE)
        }
        heading = label(R.string.app_name, 20, bold = true)
        toolbar.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        settings = button(R.string.settings) {
            if (panel != null) closeSettings()
            else confirmIfPageUnready(R.string.settings_during_load, R.string.open_settings, ::showSettings)
        }
        toolbar.addView(settings)
        content = FrameLayout(this)
        webFrame = FrameLayout(this)
        content.addView(webFrame, FrameLayout.LayoutParams(-1, -1))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SURFACE)
            addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))
            addView(spinner, LinearLayout.LayoutParams(-1, dp(3)))
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(root)
        if (prefs.getBoolean("clear_pending", false)) clearLogin()
        else address?.let { openHome(it) } ?: showSettings()
    }

    private fun showSettings() {
        if (clearPending || panel != null) return
        val existing = address
        val form = column()
        form.addView(label(if (existing == null) R.string.welcome else R.string.address, 24, bold = true))
        if (existing == null) form.addView(label(R.string.welcome_detail, 15), spaced(12))
        val edit = EditText(this).apply {
            id = View.generateViewId()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setHint(R.string.address_hint)
            setText(existing?.url.orEmpty())
            minHeight = dp(48)
        }
        form.addView(label(R.string.address, 14).apply { labelFor = edit.id }, spaced(20))
        form.addView(edit, spaced(4))
        fun connect() {
            val target = ServerAddress.parse(edit.text.toString())
            if (target == null) {
                edit.setError(getText(R.string.address_error)); edit.requestFocus(); return
            }
            if (!prefs.edit().putString("server", target.url).commit()) return toast(R.string.storage_failed)
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(edit.windowToken, 0)
            closeSettings(force = true)
            if (target != address || web == null) openHome(target)
        }
        edit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO) { connect(); true } else false
        }
        edit.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
        form.addView(button(R.string.connect, ::connect).apply {
            backgroundTintList = ColorStateList.valueOf(TEAL)
            setTextColor(Color.WHITE)
        }, spaced(16))
        if (existing != null) {
            form.addView(button(R.string.refresh) { confirmReload(fromSettings = true) }, spaced(16))
            form.addView(button(R.string.clear_data, ::confirmClear).apply {
                setTextColor(0xff9f1239.toInt())
            }, spaced(24))
        }
        displayPanel(form)
        heading.setText(if (existing == null) R.string.app_name else R.string.settings)
        settings.setText(R.string.return_to_page)
        settings.visibility = if (existing == null) View.GONE else View.VISIBLE
        edit.clearFocus()
    }

    private fun displayPanel(form: View) {
        panel?.let(content::removeView)
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            isFocusableInTouchMode = true
            setBackgroundColor(SURFACE)
            addView(form, FrameLayout.LayoutParams(-1, -2))
        }
        content.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        panel = scroll
        webFrame.visibility = View.INVISIBLE
        progress.visibility = View.INVISIBLE
        scroll.requestFocus()
    }

    private fun closeSettings(force: Boolean = false) {
        if (!force && (address == null || clearPending)) return
        panel?.let(content::removeView)
        panel = null
        webFrame.visibility = View.VISIBLE
        heading.setText(R.string.app_name)
        settings.setText(R.string.settings)
        settings.visibility = View.VISIBLE
    }

    private fun openHome(target: ServerAddress, resumeUrl: String? = null) {
        disposeWeb()
        downloads.invalidate()
        address = target
        activeAuth = null
        tried.clear()
        val url = resumeUrl?.takeIf { ServerAddress.originOf(it) == target.origin } ?: target.url
        retryUrl = url
        hideError()
        val browser = newWeb(target)
        web = browser
        webFrame.addView(browser, FrameLayout.LayoutParams(-1, -1))
        loadingMainPage = true
        browser.loadUrl(url)
    }

    @Suppress("SetJavaScriptEnabled")
    private fun newWeb(target: ServerAddress) = WebView(this).also { browser ->
        browser.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(browser, false)
        }
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (view != web || clearPending) return true
                if (!request.isForMainFrame) return false
                return route(request.url.toString(), target, request.hasGesture() || request.isRedirect)
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                // WebView's auth callback exposes only a host. Block direct requests on any
                // other port of that same host before the request can challenge for credentials.
                val blocked = url.scheme.equals("http", true) || url.scheme.equals("ws", true) ||
                    (url.host.equals(target.origin.host.trim('[', ']'), true) &&
                        ServerAddress.originOf(url.toString()) != target.origin &&
                        !url.scheme.equals("blob", true))
                return if (blocked) WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
                    emptyMap(), ByteArrayInputStream(ByteArray(0))) else null
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                if (view != web || clearPending || url == null) return
                if (ServerAddress.originOf(url) != target.origin) {
                    view.stopLoading()
                    route(url, target, false)
                    return
                }
                retryUrl = url
                loadingMainPage = true
                hideError()
                uploads.cancel()
                showProgress(8)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                // The web app uses history.pushState/replaceState between the list and issues.
                if (view == web && !clearPending && ServerAddress.originOf(url) == target.origin) {
                    retryUrl = url
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (view != web || clearPending) return
                loadingMainPage = false
                showProgress(100)
                CookieManager.getInstance().flush()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (view == web && request.isForMainFrame && response.statusCode == 401 && authDialog == null) {
                    showError(R.string.auth_canceled)
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, ssl: SslError) {
                handler.cancel()
                if (view == web && ServerAddress.originOf(ssl.url) == target.origin) {
                    showError(R.string.ssl_error)
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
                if (view == web && request.isForMainFrame) {
                    if (error == null || failure.errorCode == ERROR_FAILED_SSL_HANDSHAKE) {
                        showError(if (failure.errorCode == ERROR_FAILED_SSL_HANDSHAKE) R.string.ssl_error else R.string.load_error)
                    }
                }
            }

            override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String?) {
                if (view != web || clearPending || !loadingMainPage || !host.equals(target.origin.host, true) &&
                    !host.equals(target.origin.host.trim('[', ']'), true)) {
                    handler.cancel()
                    return
                }
                challenge(handler, target.origin, realm.orEmpty())
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (view == web) {
                    disposeWeb(stop = false)
                    showError(R.string.load_error)
                }
                return true
            }
        }
        browser.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (view == web) showProgress(newProgress)
            }

            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                if (view == web) return uploads.choose(callback, params)
                callback.onReceiveValue(null)
                return true
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                if (view != web || !canUsePage() || !isUserGesture) return false
                // The child never renders web content; it only resolves target=_blank navigation.
                val catcher = WebView(this@MainActivity)
                catcher.settings.blockNetworkLoads = true
                catcher.settings.allowFileAccess = false
                catcher.settings.allowContentAccess = false
                var handled = false
                val release = Runnable { catcher.destroy() }
                catcher.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(child: WebView, request: WebResourceRequest): Boolean {
                        if (handled) return true
                        handled = true
                        val url = request.url.toString()
                        if (view == web && canUsePage() && !route(url, target, true)) view.loadUrl(url)
                        webFrame.removeCallbacks(release)
                        webFrame.post(release)
                        return true
                    }
                }
                webFrame.postDelayed(release, 5000)
                (resultMsg.obj as WebView.WebViewTransport).webView = catcher
                resultMsg.sendToTarget()
                return true
            }
        }
        browser.setDownloadListener { url, userAgent, disposition, mime, _ ->
            if (browser == web && canUsePage()) {
                downloads.begin(url, userAgent.orEmpty(), disposition, mime, target.origin, activeAuth)
            }
        }
    }

    private fun route(url: String, target: ServerAddress, userOrRedirect: Boolean): Boolean {
        val origin = ServerAddress.originOf(url)
        if (origin == target.origin) return false
        if (origin != null && userOrRedirect) openBrowser(url)
        else if (userOrRedirect) toast(R.string.external_only)
        return true
    }

    private fun openBrowser(url: String) {
        if (ServerAddress.originOf(url) == null) return toast(R.string.external_only)
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).apply {
                selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
            })
        }.onFailure {
            toast(R.string.browser_missing)
        }
    }

    private fun challenge(handler: HttpAuthHandler, origin: HttpsOrigin, realm: String) {
        if (authDialog != null || isFinishing) return handler.cancel()
        val scope = "$origin\n$realm"
        if (handler.useHttpAuthUsernamePassword() && tried.add(scope)) {
            authStore.read(scope)?.let {
                activeAuth = realm to it
                handler.proceed(it.username, it.password)
                return
            }
        } else if (scope in tried) {
            authStore.forget(scope)
            activeAuth = null
        }
        val form = column()
        val username = EditText(this).apply {
            id = View.generateViewId()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setAutofillHints(View.AUTOFILL_HINT_USERNAME)
        }
        val password = EditText(this).apply {
            id = View.generateViewId()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setAutofillHints(View.AUTOFILL_HINT_PASSWORD)
        }
        val remember = CheckBox(this).apply { setText(R.string.auth_remember); minHeight = dp(48) }
        form.addView(label(R.string.auth_user, 14).apply { labelFor = username.id })
        form.addView(username, spaced(4))
        form.addView(label(R.string.auth_password, 14).apply { labelFor = password.id }, spaced(12))
        form.addView(password, spaced(4))
        form.addView(remember, spaced(12))
        val scroll = ScrollView(this).apply { addView(form) }
        authHandler = handler
        val prompt = AlertDialog.Builder(this).setTitle(R.string.auth_title)
            .setMessage(getString(R.string.auth_message, origin.authority)).setView(scroll)
            .setNegativeButton(android.R.string.cancel) { _, _ -> cancelAuth(showFailure = true) }
            .setPositiveButton(R.string.auth_confirm, null)
            .setOnCancelListener { cancelAuth(showFailure = true) }.create()
        authDialog = prompt
        prompt.show()
        prompt.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val user = username.text.toString()
            if (user.isBlank() || ':' in user) {
                username.error = getText(R.string.auth_invalid)
                username.requestFocus()
            } else {
                val value = BasicCredentials(user, password.text.toString())
                if (remember.isChecked) {
                    if (!authStore.save(scope, value)) toast(R.string.auth_save_failed)
                } else authStore.forget(scope)
                tried.add(scope)
                activeAuth = realm to value
                authHandler = null
                authDialog = null
                prompt.dismiss()
                handler.proceed(value.username, value.password)
            }
        }
    }

    private fun cancelAuth(showFailure: Boolean = false) {
        authHandler?.cancel()
        authHandler = null
        authDialog?.dismiss()
        authDialog = null
        if (showFailure) showError(R.string.auth_canceled)
    }

    private fun confirmClear() {
        AlertDialog.Builder(this).setTitle(R.string.clear_data).setMessage(R.string.clear_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.clear_now) { _, _ -> clearLogin() }.show()
    }

    private fun clearLogin() {
        if (clearPending) return
        if (!prefs.edit().putBoolean("clear_pending", true).commit()) return toast(R.string.clear_failed)
        clearPending = true
        activeAuth = null
        downloads.invalidate()
        val old = web
        old?.clearCache(true)
        old?.clearHistory()
        old?.clearFormData()
        disposeWeb()
        displayPanel(column().apply { addView(label(R.string.clear_progress, 18, bold = true)) })
        settings.visibility = View.GONE
        val authCleared = authStore.clear()
        WebViewDatabase.getInstance(this).apply { clearHttpAuthUsernamePassword(); clearFormData() }
        WebStorage.getInstance().deleteAllData()
        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies {
            cookies.flush()
            WebStorage.getInstance().getOrigins { origins ->
                if (authCleared && !cookies.hasCookies() && origins.isNullOrEmpty()) {
                    val done = prefs.edit().remove("clear_pending")
                    // Drop the whole WebView profile for future launches (also clears in-memory HTTP auth).
                    if (Build.VERSION.SDK_INT >= 28) done.putString("profile_suffix", java.util.UUID.randomUUID().toString())
                    if (done.commit()) {
                        finishAndRemoveTask()
                        Process.killProcess(Process.myPid())
                        return@getOrigins
                    }
                }
                clearPending = false
                displayPanel(column().apply {
                    addView(label(R.string.clear_failed, 16))
                    addView(button(R.string.retry, ::clearLogin), spaced(16))
                })
            }
        }
    }

    private fun canUsePage() = !clearPending && panel == null &&
        ServerAddress.originOf(web?.url) == address?.origin && web != null && error == null

    private fun confirmReload(fromSettings: Boolean) {
        if (clearPending || isFinishing || navigationDialog != null) return
        val currentPanel = panel
        val currentWeb = web
        val currentError = error
        val currentAddress = address ?: return
        val dialog = AlertDialog.Builder(this)
            .setMessage(R.string.reload_warning)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.reload_confirm) { _, _ ->
                if (!clearPending && !isFinishing && panel === currentPanel && web === currentWeb &&
                    address == currentAddress && (fromSettings || error === currentError)) {
                    if (fromSettings) closeSettings()
                    reload()
                }
            }.create()
        dialog.setOnDismissListener { navigationDialog = null }
        navigationDialog = dialog
        dialog.show()
    }

    private fun reload() {
        if (clearPending || panel != null) return
        tried.clear()
        val current = web
        if (current == null) { address?.let { openHome(it, retryUrl) }; return }
        val hadError = error != null
        hideError()
        loadingMainPage = true
        if (hadError || ServerAddress.originOf(current.url) != address?.origin) {
            (retryUrl ?: address?.url)?.let(current::loadUrl)
        } else current.reload()
    }

    private fun showProgress(percent: Int) {
        progress.progress = percent
        progress.visibility = if (percent in 1..99 && panel == null && error == null) View.VISIBLE else View.INVISIBLE
    }

    private fun showError(message: Int) {
        if (clearPending || isFinishing) return
        hideError()
        progress.visibility = View.INVISIBLE
        val box = column().apply {
            setBackgroundColor(SURFACE)
            addView(label(message, 18, bold = true))
            addView(button(R.string.retry) { confirmReload(fromSettings = false) }, spaced(16))
        }
        val wrapper = ScrollView(this).apply { setBackgroundColor(SURFACE); addView(box) }
        webFrame.addView(wrapper, FrameLayout.LayoutParams(-1, -1))
        error = wrapper
    }

    private fun hideError() {
        error?.let(webFrame::removeView)
        error = null
    }

    @Deprecated("Activity result callbacks are used for external Android intents.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (!uploads.onResult(requestCode, resultCode, data)) downloads.onResult(requestCode, resultCode, data)
    }

    @Deprecated("Handle Android navigation before finishing the Activity.")
    override fun onBackPressed() {
        if (clearPending) return
        if (panel != null) {
            if (address != null && !prefs.getBoolean("clear_pending", false)) closeSettings() else finish()
            return
        }
        confirmIfPageUnready(R.string.back_during_load, R.string.leave_page, ::backInWeb)
    }

    private fun confirmIfPageUnready(message: Int, confirm: Int, action: () -> Unit) {
        if (clearPending || navigationDialog != null || pageProbeTimeout != null) return
        val view = web
        val url = view?.url
        fun stillCurrent() = view == web && view?.url == url && panel == null && !clearPending && !isFinishing
        fun ask() {
            val dialog = AlertDialog.Builder(this).setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(confirm) { _, _ -> if (stillCurrent()) action() }
                .create()
            dialog.setOnDismissListener { navigationDialog = null }
            navigationDialog = dialog
            dialog.show()
        }
        if (view == null || loadingMainPage || error != null || view.progress < 100) {
            ask()
            return
        }
        val path = url?.let { Uri.parse(it).pathSegments }
        if (path?.size != 3 || path[1] != "issues" || ServerAddress.originOf(url) != address?.origin) {
            action()
            return
        }
        // The document can finish before the task's data has populated the page.
        // Read the existing issue-view marker, not spinner classes or network timing.
        lateinit var timeout: Runnable
        fun finishProbe(ready: Boolean) {
            if (pageProbeTimeout !== timeout) return
            pageProbeTimeout = null
            webFrame.removeCallbacks(timeout)
            if (!stillCurrent()) return
            if (ready && error == null && !loadingMainPage) action() else ask()
        }
        timeout = Runnable { finishProbe(false) }
        pageProbeTimeout = timeout
        webFrame.postDelayed(timeout, 1000)
        view.evaluateJavascript("Boolean(document.querySelector('[data-mc=\"issue-detail\"][data-view=\"page\"]'))") {
            finishProbe(it == "true")
        }
    }

    private fun backInWeb() {
        val view = web
        if (view != null && view.canGoBack()) {
            val list = view.copyBackForwardList()
            val previous = list.getItemAtIndex(list.currentIndex - 1)?.url
            if (ServerAddress.originOf(previous) == address?.origin) {
                hideError()
                view.goBack()
                return
            }
        }
        finish()
    }

    override fun onStop() {
        super.onStop()
        if (!clearPending && web != null) CookieManager.getInstance().flush()
    }

    override fun onDestroy() {
        navigationDialog?.dismiss()
        disposeWeb()
        downloads.close()
        super.onDestroy()
    }

    private fun disposeWeb(stop: Boolean = true) {
        cancelAuth()
        uploads.cancel()
        val current = web
        web = null
        loadingMainPage = false
        pageProbeTimeout?.let(webFrame::removeCallbacks)
        pageProbeTimeout = null
        if (stop) current?.stopLoading()
        current?.let(webFrame::removeView)
        current?.destroy()
    }

    private fun dp(dp: Int): Int = (dp * resources.displayMetrics.density + .5f).toInt()
    private fun spaced(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(24), dp(24), dp(24))
    }
    private fun label(text: Int, size: Int, bold: Boolean = false) = TextView(this).apply {
        setText(text)
        textSize = size.toFloat()
        setTextColor(INK)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun button(text: Int, action: () -> Unit) = Button(this).apply {
        setText(text)
        setAllCaps(false)
        minWidth = dp(48)
        minHeight = dp(48)
        setOnClickListener { action() }
    }

    private companion object {
        val SURFACE = 0xfff8fafc.toInt()
        val TEAL = 0xff0f766e.toInt()
        val INK = 0xff0f172a.toInt()
    }
}
