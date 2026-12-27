package com.ankush.nextdnsportal

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class MainActivity : Activity() {

    private lateinit var rootLayout: FrameLayout
    private lateinit var mainColumn: LinearLayout
    private lateinit var lockOverlay: LinearLayout
    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var topBar: LinearLayout
    private lateinit var bottomDock: LinearLayout
    private lateinit var txtStatus: TextView
    private lateinit var txtProfileId: TextView
    private lateinit var btnDesktopToggle: TextView
    private lateinit var btnToggleHud: TextView
    private lateinit var btnLockToggle: TextView

    private var isDesktopMode = false
    private var isHudCollapsed = false
    private var isBiometricEnabled = true
    private var isUnlocked = false
    private var isWebViewPaused = false
    private var detectedProfileId: String = ""
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var biometricCancelSignal: CancellationSignal? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val prefs by lazy {
        getSharedPreferences("nextdns_secure_vault", Context.MODE_PRIVATE)
    }

    companion object {
        private const val BASE_URL = "https://my.nextdns.io/"
        private const val FILE_CHOOSER_REQUEST = 1001
        private const val KEYSTORE_ALIAS = "NextDnsPortalHardwareAes256Key"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128

        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 15; Pixel 9 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Prevent screenshots & app-switcher preview leaks of DNS logs/credentials
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.parseColor("#0B0F19")
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.parseColor("#0B0F19")

        ensureHardwareKeyExists()

        isDesktopMode = prefs.getBoolean("desktop_mode", false)
        isBiometricEnabled = prefs.getBoolean("biometric_lock_enabled", true)
        detectedProfileId = decryptString(prefs.getString("enc_profile_id", "") ?: "")

        setupCookies()
        buildUi()
        configureWebView()

        if (isBiometricEnabled && canAuthenticateDevice()) {
            showLockScreen()
        } else {
            unlockAndResumeForeground()
        }
    }

    // =========================================================================
    // 1. ANDROID KEYSTORE HARDWARE AES-256-GCM ENCRYPTION
    // =========================================================================

    private fun ensureHardwareKeyExists() {
        try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (!keyStore.containsAlias(KEYSTORE_ALIAS)) {
                val keyGenerator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES,
                    ANDROID_KEYSTORE
                )
                val spec = KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build()
                keyGenerator.init(spec)
                keyGenerator.generateKey()
            }
        } catch (_: Exception) {
            // Fallback handled safely in encryptString/decryptString
        }
    }

    private fun getHardwareSecretKey(): SecretKey? {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (keyStore.getEntry(KEYSTORE_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
        } catch (_: Exception) {
            null
        }
    }

    private fun encryptString(plainText: String): String {
        if (plainText.isEmpty()) return ""
        return try {
            val secretKey = getHardwareSecretKey() ?: return ""
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv // 12-byte random GCM IV
            val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val ctB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
            "$ivB64:$ctB64"
        } catch (_: Exception) {
            ""
        }
    }

    private fun decryptString(payload: String): String {
        if (payload.isEmpty() || !payload.contains(":")) return ""
        return try {
            val parts = payload.split(":", limit = 2)
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
            val secretKey = getHardwareSecretKey() ?: return ""
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    // =========================================================================
    // 2. NATIVE BIOMETRIC FINGERPRINT / DEVICE CREDENTIAL GATE
    // =========================================================================

    private fun canAuthenticateDevice(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bm = getSystemService(Context.BIOMETRIC_SERVICE) as? BiometricManager
            val res = bm?.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            res == BiometricManager.BIOMETRIC_SUCCESS
        } else {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            km?.isDeviceSecure == true
        }
    }

    private fun showLockScreen() {
        isUnlocked = false
        pauseWebViewCompletely()
        lockOverlay.visibility = View.VISIBLE
        mainColumn.visibility = View.INVISIBLE
        btnToggleHud.visibility = View.GONE
        triggerBiometricPrompt()
    }

    private fun triggerBiometricPrompt() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            unlockAndResumeForeground()
            return
        }

        biometricCancelSignal?.cancel()
        biometricCancelSignal = CancellationSignal()

        val builder = BiometricPrompt.Builder(this)
            .setTitle("NextDNS Portal Locked")
            .setSubtitle("Verify fingerprint to access DNS profiles & logs")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }

        builder.build().authenticate(
            biometricCancelSignal!!,
            mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    mainHandler.post { unlockAndResumeForeground() }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    mainHandler.post {
                        toast("Locked: $errString")
                    }
                }
            }
        )
    }

    private fun unlockAndResumeForeground() {
        isUnlocked = true
        lockOverlay.visibility = View.GONE
        mainColumn.visibility = View.VISIBLE
        btnToggleHud.visibility = View.VISIBLE
        resumeWebViewForeground()

        if (webView.url.isNullOrEmpty() || webView.url == "about:blank") {
            val savedUrl = decryptString(prefs.getString("enc_last_url", "") ?: "")
            val target = if (savedUrl.startsWith("https://my.nextdns.io")) savedUrl else BASE_URL
            webView.loadUrl(target)
        }
    }

    // =========================================================================
    // 3. STRICT FOREGROUND-ONLY NETWORK & ENGINE LIFECYCLE
    // =========================================================================

    override fun onResume() {
        super.onResume()
        if (isBiometricEnabled && canAuthenticateDevice() && !isUnlocked) {
            showLockScreen()
        } else {
            resumeWebViewForeground()
        }
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        pauseWebViewCompletely()
    }

    override fun onStop() {
        super.onStop()
        // Re-lock immediately when leaving app to background/home screen
        if (isBiometricEnabled && canAuthenticateDevice()) {
            isUnlocked = false
            lockOverlay.visibility = View.VISIBLE
            mainColumn.visibility = View.INVISIBLE
            btnToggleHud.visibility = View.GONE
        }
        pauseWebViewCompletely()
    }

    override fun onDestroy() {
        biometricCancelSignal?.cancel()
        try {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.clearHistory()
            webView.removeAllViews()
            webView.destroy()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun pauseWebViewCompletely() {
        if (!::webView.isInitialized || isWebViewPaused) return
        isWebViewPaused = true
        webView.stopLoading()
        webView.onPause()
        webView.pauseTimers() // Halts all background JS timers, analytics polling & network fetches
        webView.settings.blockNetworkLoads = true
    }

    private fun resumeWebViewForeground() {
        if (!::webView.isInitialized || !isWebViewPaused) return
        isWebViewPaused = false
        webView.settings.blockNetworkLoads = false
        webView.resumeTimers()
        webView.onResume()
    }

    // =========================================================================
    // 4. UI & HARDENED WEBVIEW SETUP
    // =========================================================================

    private fun setupCookies() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.flush()
    }

    private fun buildUi() {
        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B0F19"))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            rootLayout.setOnApplyWindowInsetsListener { v, windowInsets ->
                val insets = windowInsets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.ime()
                )
                v.setPadding(insets.left, insets.top, insets.right, insets.bottom)
                windowInsets
            }
        } else {
            @Suppress("DEPRECATION")
            rootLayout.setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom
                )
                insets
            }
        }

        mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#111827"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        val badge = TextView(this).apply {
            text = "ND"
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundRect("#007AFF", 8)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        }

        val titleStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val txtTitle = TextView(this).apply {
            text = "NextDNS Portal"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
        }

        txtStatus = TextView(this).apply {
            text = "AES-256 • Foreground Only"
            setTextColor(Color.parseColor("#34D399"))
            textSize = 10f
        }

        titleStack.addView(txtTitle)
        titleStack.addView(txtStatus)

        txtProfileId = TextView(this).apply {
            text = if (detectedProfileId.isNotEmpty()) "ID: $detectedProfileId" else "Set ID"
            setTextColor(Color.parseColor("#60A5FA"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(dp(7), dp(4), dp(7), dp(4))
            background = roundRect("#1E293B", 6)
            setOnClickListener { copyPrivateDnsHostname() }
            setOnLongClickListener {
                showManualProfileIdDialog()
                true
            }
        }

        val btnQuickBlock = makeChipButton("+Rule", "#7F1D1D", "#FCA5A5") {
            showQuickDomainDialog()
        }

        val btnVault = makeChipButton("Vault", "#1F2937", "#E5E7EB") {
            showCredentialVaultDialog()
        }

        val btnPrivateDns = makeChipButton("DNS", "#1E3A8A", "#93C5FD") {
            openAndroidPrivateDnsSettings()
        }

        topBar.addView(badge)
        topBar.addView(titleStack)
        topBar.addView(txtProfileId)
        topBar.addView(space(5))
        topBar.addView(btnQuickBlock)
        topBar.addView(space(5))
        topBar.addView(btnVault)
        topBar.addView(space(5))
        topBar.addView(btnPrivateDns)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3))
            max = 100
            @Suppress("DEPRECATION")
            progressDrawable.setColorFilter(Color.parseColor("#007AFF"), android.graphics.PorterDuff.Mode.SRC_IN)
            visibility = View.GONE
        }

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setBackgroundColor(Color.parseColor("#0B0F19"))
        }

        bottomDock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#111827"))
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        val navScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tabs = listOf(
            "Profiles" to "",
            "Setup" to "setup",
            "Security" to "security",
            "Privacy" to "privacy",
            "Parental" to "parental-control",
            "Denylist" to "denylist",
            "Allowlist" to "allowlist",
            "Analytics" to "analytics",
            "Logs" to "logs",
            "Settings" to "settings"
        )

        for ((label, slug) in tabs) {
            navRow.addView(makeChipButton(label, "#1F2937", "#F9FAFB") {
                if (slug.isEmpty()) {
                    webView.loadUrl(BASE_URL)
                } else {
                    navigateProfileTab(slug)
                }
            })
            navRow.addView(space(6))
        }

        btnDesktopToggle = makeChipButton(
            if (isDesktopMode) "Desktop: ON" else "Desktop: OFF",
            if (isDesktopMode) "#065F46" else "#1F2937",
            "#F9FAFB"
        ) {
            toggleDesktopMode()
        }
        navRow.addView(btnDesktopToggle)
        navRow.addView(space(6))

        btnLockToggle = makeChipButton(
            if (isBiometricEnabled) "Lock: ON" else "Lock: OFF",
            if (isBiometricEnabled) "#1E3A8A" else "#1F2937",
            "#F9FAFB"
        ) {
            toggleBiometricSetting()
        }
        navRow.addView(btnLockToggle)
        navRow.addView(space(6))

        navRow.addView(makeChipButton("Reload", "#1F2937", "#93C5FD") {
            webView.reload()
        })

        navScroll.addView(navRow)
        bottomDock.addView(navScroll)

        mainColumn.addView(topBar)
        mainColumn.addView(progressBar)
        mainColumn.addView(webView)
        mainColumn.addView(bottomDock)

        btnToggleHud = TextView(this).apply {
            text = "▲"
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundRect("#CC1E293B", 14)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                setMargins(0, 0, dp(12), dp(54))
            }
            setOnClickListener { toggleHudBars() }
        }

        // Biometric Lock Overlay Screen
        lockOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0B0F19"))
            setPadding(dp(28), dp(28), dp(28), dp(28))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val lockBadge = TextView(this).apply {
            text = "ND"
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundRect("#007AFF", 18)
            layoutParams = LinearLayout.LayoutParams(dp(68), dp(68))
        }

        val lockTitle = TextView(this).apply {
            text = "NextDNS Portal Protected"
            setTextColor(Color.WHITE)
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18), 0, dp(6))
        }

        val lockSub = TextView(this).apply {
            text = "Hardware AES-256 Encrypted • Foreground-Only Mode"
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(24))
        }

        val btnUnlockNow = makeChipButton("Unlock with Fingerprint", "#007AFF", "#FFFFFF") {
            triggerBiometricPrompt()
        }.apply {
            textSize = 14f
            setPadding(dp(22), dp(12), dp(22), dp(12))
        }

        lockOverlay.addView(lockBadge)
        lockOverlay.addView(lockTitle)
        lockOverlay.addView(lockSub)
        lockOverlay.addView(btnUnlockNow)

        rootLayout.addView(mainColumn)
        rootLayout.addView(btnToggleHud)
        rootLayout.addView(lockOverlay)
        setContentView(rootLayout)
    }

    inner class NextDnsBridge {
        @JavascriptInterface
        fun onUrlChanged(newUrl: String) {
            if (!isUnlocked) return
            mainHandler.post {
                if (newUrl.startsWith("https://my.nextdns.io")) {
                    extractAndSaveProfileId(newUrl)
                    prefs.edit().putString("enc_last_url", encryptString(newUrl)).apply()
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        // Block third-party tracking cookies; NextDNS first-party session cookies remain intact
        cookieManager.setAcceptThirdPartyCookies(webView, false)

        webView.addJavascriptInterface(NextDnsBridge(), "AndroidPortal")

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            // Hardened file/content isolation against local file theft vulnerabilities
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            saveFormData = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
            userAgentString = if (isDesktopMode) DESKTOP_UA else MOBILE_UA
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (!url.startsWith("https://") || !(Uri.parse(url).host?.endsWith("nextdns.io") == true)) {
                toast("Blocked untrusted download")
                return@setDownloadListener
            }
            try {
                val request = DownloadManager.Request(Uri.parse(url))
                request.setMimeType(mimeType)
                val cookies = CookieManager.getInstance().getCookie(url)
                request.addRequestHeader("cookie", cookies)
                request.addRequestHeader("User-Agent", userAgent)
                request.setTitle(URLUtil.guessFileName(url, contentDisposition, mimeType))
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                request.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    URLUtil.guessFileName(url, contentDisposition, mimeType)
                )
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
                toast("Downloading file to Downloads...")
            } catch (_: Exception) {
                toast("Download failed")
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress in 1..99) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                } else {
                    progressBar.visibility = View.GONE
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback
                return try {
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, FILE_CHOOSER_REQUEST)
                    true
                } catch (e: Exception) {
                    fileUploadCallback = null
                    toast("File picker unavailable")
                    false
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return true
                val scheme = uri.scheme?.lowercase() ?: ""
                val host = uri.host?.lowercase() ?: ""

                // Strict HTTPS-only enforcement; block cleartext HTTP or javascript:/file: schemes
                if (scheme != "https") {
                    toast("Blocked non-HTTPS navigation")
                    return true
                }

                return if (host == "my.nextdns.io" || host.endsWith(".nextdns.io")) {
                    false
                } else {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                    } catch (_: Exception) {
                        toast("Cannot open external link")
                    }
                    true
                }
            }

            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                // Strict TLS certificate validation — never proceed on MITM/invalid certs
                handler?.cancel()
                toast("Security Alert: Invalid SSL Certificate Blocked")
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (url != null && url.startsWith("https://my.nextdns.io")) {
                    extractAndSaveProfileId(url)
                    prefs.edit().putString("enc_last_url", encryptString(url)).apply()
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                txtStatus.text = "Loading..."
                url?.let { extractAndSaveProfileId(it) }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
                if (url != null && url.startsWith("https://my.nextdns.io")) {
                    prefs.edit().putString("enc_last_url", encryptString(url)).apply()
                    extractAndSaveProfileId(url)
                }
                txtStatus.text = if (isDesktopMode) "AES-256 • Desktop (1150px)" else "AES-256 • Mobile View"
                injectSpaWatcherAndViewport()
                injectAutoFillIfLoginPage()
            }
        }
    }

    private fun extractAndSaveProfileId(url: String) {
        val regex = Regex("""https://my\.nextdns\.io/([a-zA-Z0-9]{5,12})(?:/|$|\?|#)""")
        val match = regex.find(url)
        val candidate = match?.groupValues?.getOrNull(1)
        val reserved = setOf("login", "signup", "account", "reset", "logout", "settings", "billing")
        if (!candidate.isNullOrEmpty() && candidate.lowercase() !in reserved) {
            if (detectedProfileId != candidate) {
                detectedProfileId = candidate
                prefs.edit().putString("enc_profile_id", encryptString(candidate)).apply()
                txtProfileId.text = "ID: $candidate"
            }
        }
    }

    private fun navigateProfileTab(tab: String) {
        if (detectedProfileId.isEmpty()) {
            webView.url?.let { extractAndSaveProfileId(it) }
        }
        if (detectedProfileId.isEmpty()) {
            toast("Select a profile or tap 'Set ID' at top")
            webView.loadUrl(BASE_URL)
            return
        }
        txtStatus.text = "Opening $tab..."
        webView.loadUrl("https://my.nextdns.io/$detectedProfileId/$tab")
    }

    private fun injectSpaWatcherAndViewport() {
        val viewportContent = if (isDesktopMode) {
            "width=1150, initial-scale=0.35, user-scalable=yes"
        } else {
            "width=device-width, initial-scale=1.0, user-scalable=yes"
        }

        val js = """
            (function() {
                var meta = document.querySelector('meta[name="viewport"]');
                if (!meta) {
                    meta = document.createElement('meta');
                    meta.name = 'viewport';
                    document.head.appendChild(meta);
                }
                meta.setAttribute('content', '$viewportContent');

                if (!window._portalHooked) {
                    window._portalHooked = true;
                    var notify = function() {
                        if (window.location.origin === 'https://my.nextdns.io' &&
                            window.AndroidPortal && window.AndroidPortal.onUrlChanged) {
                            window.AndroidPortal.onUrlChanged(window.location.href);
                        }
                    };
                    var origPush = history.pushState;
                    history.pushState = function() {
                        origPush.apply(this, arguments);
                        notify();
                    };
                    var origReplace = history.replaceState;
                    history.replaceState = function() {
                        origReplace.apply(this, arguments);
                        notify();
                    };
                    window.addEventListener('popstate', notify);
                    notify();
                }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun toggleDesktopMode() {
        isDesktopMode = !isDesktopMode
        prefs.edit().putBoolean("desktop_mode", isDesktopMode).apply()
        btnDesktopToggle.text = if (isDesktopMode) "Desktop: ON" else "Desktop: OFF"
        btnDesktopToggle.background = roundRect(if (isDesktopMode) "#065F46" else "#1F2937", 8)

        webView.settings.userAgentString = if (isDesktopMode) DESKTOP_UA else MOBILE_UA
        webView.setInitialScale(if (isDesktopMode) 35 else 0)
        txtStatus.text = if (isDesktopMode) "AES-256 • Desktop (1150px)" else "AES-256 • Mobile View"
        webView.reload()
    }

    private fun toggleBiometricSetting() {
        if (!canAuthenticateDevice()) {
            toast("Set up Fingerprint or Screen Lock in Android Settings first")
            return
        }
        isBiometricEnabled = !isBiometricEnabled
        prefs.edit().putBoolean("biometric_lock_enabled", isBiometricEnabled).apply()
        btnLockToggle.text = if (isBiometricEnabled) "Lock: ON" else "Lock: OFF"
        btnLockToggle.background = roundRect(if (isBiometricEnabled) "#1E3A8A" else "#1F2937", 8)
        toast(if (isBiometricEnabled) "Biometric Lock Enabled" else "Biometric Lock Disabled")
    }

    private fun copyPrivateDnsHostname() {
        if (detectedProfileId.isEmpty()) {
            showManualProfileIdDialog()
            return
        }
        val hostname = "$detectedProfileId.dns.nextdns.io"
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("NextDNS Hostname", hostname)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        clipboard.setPrimaryClip(clip)
        toast("Copied: $hostname")
    }

    private fun showManualProfileIdDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }

        val info = TextView(this).apply {
            text = "Enter your 6-character NextDNS Profile ID (stored AES-256 encrypted):"
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(0, 0, 0, dp(10))
        }

        val inputId = EditText(this).apply {
            hint = "e.g. a1b2c3"
            setText(detectedProfileId)
        }

        container.addView(info)
        container.addView(inputId)

        AlertDialog.Builder(this)
            .setTitle("Set Active Profile ID")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val clean = inputId.text.toString().trim().lowercase()
                if (clean.matches(Regex("^[a-z0-9]{5,12}$"))) {
                    detectedProfileId = clean
                    prefs.edit().putString("enc_profile_id", encryptString(clean)).apply()
                    txtProfileId.text = "ID: $clean"
                    webView.loadUrl("https://my.nextdns.io/$clean/setup")
                } else {
                    toast("Invalid Profile ID format")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showQuickDomainDialog() {
        if (detectedProfileId.isEmpty()) {
            toast("Select or set a Profile ID first")
            return
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }

        val info = TextView(this).apply {
            text = "Add a domain to profile $detectedProfileId (foreground only, zero notifications):"
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(0, 0, 0, dp(10))
        }

        val inputDomain = EditText(this).apply {
            hint = "example.com"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }

        container.addView(info)
        container.addView(inputDomain)

        AlertDialog.Builder(this)
            .setTitle("Quick Domain Rule")
            .setView(container)
            .setPositiveButton("Add to Denylist") { _, _ ->
                submitDomainToTab(inputDomain.text.toString().trim(), "denylist")
            }
            .setNeutralButton("Add to Allowlist") { _, _ ->
                submitDomainToTab(inputDomain.text.toString().trim(), "allowlist")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun submitDomainToTab(domain: String, tab: String) {
        if (domain.isEmpty()) return
        val domainB64 = Base64.encodeToString(domain.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        webView.loadUrl("https://my.nextdns.io/$detectedProfileId/$tab")
        mainHandler.postDelayed({
            if (!isUnlocked || isWebViewPaused) return@postDelayed
            val js = """
                (function() {
                    var input = document.querySelector('input[type="text"], input[placeholder*="domain" i], input[placeholder*="example" i]');
                    if (input) {
                        var nativeSetter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                        nativeSetter.call(input, atob('$domainB64'));
                        input.dispatchEvent(new Event('input', { bubbles: true }));
                        input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                    }
                })();
            """.trimIndent()
            webView.evaluateJavascript(js, null)
        }, 1400)
    }

    private fun openAndroidPrivateDnsSettings() {
        if (detectedProfileId.isNotEmpty()) {
            copyPrivateDnsHostname()
        } else {
            toast("Opening Network & Private DNS Settings")
        }
        try {
            startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
                toast("Open Settings > Network & internet > Private DNS")
            }
        }
    }

    private fun toggleHudBars() {
        isHudCollapsed = !isHudCollapsed
        val vis = if (isHudCollapsed) View.GONE else View.VISIBLE
        topBar.visibility = vis
        bottomDock.visibility = vis
        btnToggleHud.text = if (isHudCollapsed) "▼" else "▲"
        val params = btnToggleHud.layoutParams as FrameLayout.LayoutParams
        params.bottomMargin = if (isHudCollapsed) dp(14) else dp(54)
        btnToggleHud.layoutParams = params
    }

    private fun showCredentialVaultDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }

        val info = TextView(this).apply {
            text = "Encrypted with Android Keystore Hardware AES-256-GCM. Never backed up to cloud."
            textSize = 12f
            setTextColor(Color.parseColor("#34D399"))
            setPadding(0, 0, 0, dp(12))
        }

        val inputEmail = EditText(this).apply {
            hint = "NextDNS Email"
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setText(decryptString(prefs.getString("enc_vault_email", "") ?: ""))
        }

        val inputPass = EditText(this).apply {
            hint = "NextDNS Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(decryptString(prefs.getString("enc_vault_pass", "") ?: ""))
        }

        container.addView(info)
        container.addView(inputEmail)
        container.addView(inputPass)

        AlertDialog.Builder(this)
            .setTitle("AES-256 Encrypted Vault")
            .setView(container)
            .setPositiveButton("Encrypt & Fill") { _, _ ->
                val email = inputEmail.text.toString().trim()
                val pass = inputPass.text.toString()
                prefs.edit()
                    .putString("enc_vault_email", encryptString(email))
                    .putString("enc_vault_pass", encryptString(pass))
                    .apply()
                toast("Encrypted in Hardware Keystore")
                injectAutoFillIfLoginPage()
            }
            .setNeutralButton("Wipe All Data") { _, _ ->
                clearSessionData()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun injectAutoFillIfLoginPage() {
        if (!isUnlocked) return
        val currentUrl = webView.url ?: return
        if (!currentUrl.startsWith("https://my.nextdns.io")) return

        val email = decryptString(prefs.getString("enc_vault_email", "") ?: "")
        val pass = decryptString(prefs.getString("enc_vault_pass", "") ?: "")
        if (email.isEmpty() || pass.isEmpty()) return

        val emailB64 = Base64.encodeToString(email.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        val passB64 = Base64.encodeToString(pass.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)

        val js = """
            (function() {
                if (window.location.origin !== 'https://my.nextdns.io') return;
                var emailInput = document.querySelector('input[type="email"], input[name="email"]');
                var passInput = document.querySelector('input[type="password"], input[name="password"]');
                if (emailInput && passInput && !emailInput.value) {
                    var nativeSetter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                    nativeSetter.call(emailInput, atob('$emailB64'));
                    emailInput.dispatchEvent(new Event('input', { bubbles: true }));
                    nativeSetter.call(passInput, atob('$passB64'));
                    passInput.dispatchEvent(new Event('input', { bubbles: true }));
                }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun clearSessionData() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        webView.clearCache(true)
        webView.clearHistory()
        detectedProfileId = ""
        prefs.edit().clear().apply()
        txtProfileId.text = "Set ID"
        webView.loadUrl(BASE_URL)
        toast("All cookies, cache & encrypted vault wiped")
    }

    private fun makeChipButton(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(fgHex))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = roundRect(bgHex, 8)
            setPadding(dp(9), dp(6), dp(9), dp(6))
            setOnClickListener { onClick() }
        }
    }

    private fun roundRect(hexColor: String, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(hexColor))
        }
    }

    private fun space(widthDp: Int): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(widthDp), 1)
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == FILE_CHOOSER_REQUEST) {
            val results = if (resultCode == RESULT_OK && data?.data != null) {
                arrayOf(data.data!!)
            } else {
                null
            }
            fileUploadCallback?.onReceiveValue(results)
            fileUploadCallback = null
            return
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!isUnlocked) {
            finish()
            return
        }
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }
}
