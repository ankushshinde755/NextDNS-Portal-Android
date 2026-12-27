package com.ankush.nextdnsportal

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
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
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Locale
import java.util.regex.Pattern
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class MainActivity : Activity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var mainLayout: LinearLayout
    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var topBar: LinearLayout
    private lateinit var bottomDockContainer: LinearLayout
    private lateinit var bottomScroll: HorizontalScrollView
    private lateinit var profileChip: TextView
    private lateinit var desktopBtn: TextView
    private lateinit var lockToggleBtn: TextView
    private lateinit var toggleHudBtn: TextView
    private lateinit var lockOverlay: LinearLayout
    private lateinit var lockStatusText: TextView

    private val tabButtons = mutableMapOf<String, TextView>()
    private var activeTabSlug: String = ""

    private lateinit var prefs: SharedPreferences
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private var detectedProfileId: String? = null
    private var isDesktopMode = false
    private var isHudCollapsed = false
    private var isUnlocked = false
    private var isAuthInProgress = false
    private var biometricCancelSignal: CancellationSignal? = null
    private var backCallback: OnBackInvokedCallback? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val profilePattern = Pattern.compile("^/([a-zA-Z0-9]{6})(?:/([^/?#]+))?")
    private val mobileUserAgent =
        "Mozilla/5.0 (Linux; Android 15; Pixel 9 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private val desktopUserAgent =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    companion object {
        private const val REQUEST_FILE_CHOOSER = 1001
        private const val PREFS_NAME = "nextdns_secure_vault"
        private const val KEYSTORE_ALIAS = "NextDnsPortalMasterKey_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"

        private const val KEY_ENC_EMAIL = "enc_vault_email"
        private const val KEY_ENC_PASS = "enc_vault_pass"
        private const val KEY_ENC_PROFILE_ID = "enc_profile_id"
        private const val KEY_ENC_LAST_URL = "enc_last_url"
        private const val KEY_ENC_SAVED_PROFILES = "enc_saved_profiles"
        private const val KEY_DESKTOP = "desktop_mode"
        private const val KEY_BIOMETRIC_ENABLED = "biometric_lock_enabled"
        private const val BASE_URL = "https://my.nextdns.io/"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        configureSystemBars()

        ensureHardwareKey()
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        detectedProfileId = decryptString(prefs.getString(KEY_ENC_PROFILE_ID, null))
        isDesktopMode = prefs.getBoolean(KEY_DESKTOP, false)

        if (detectedProfileId != null) {
            recordProfileId(detectedProfileId!!)
        }

        buildUi()
        configureWebView()
        registerBackNavigation()

        if (isBiometricLockEnabled()) {
            showLockScreen(autoPrompt = true)
        } else {
            isUnlocked = true
            startForegroundWebSession()
        }
    }

    @Suppress("DEPRECATION")
    private fun configureSystemBars() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = Color.parseColor("#090D16")
            window.navigationBarColor = Color.parseColor("#0D1320")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.decorView.windowInsetsController?.setSystemBarsAppearance(
                0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        }
    }

    private fun registerBackNavigation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback = OnBackInvokedCallback {
                handleBackAction()
            }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                backCallback!!
            )
        }
    }

    private fun handleBackAction() {
        if (!isUnlocked) {
            moveTaskToBack(true)
            return
        }
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            finish()
        }
    }

    private fun startForegroundWebSession() {
        webView.settings.blockNetworkLoads = false
        webView.onResume()
        webView.resumeTimers()

        if (webView.url.isNullOrEmpty() || webView.url == "about:blank") {
            val savedUrl = decryptString(prefs.getString(KEY_ENC_LAST_URL, null))
            val startUrl = if (!savedUrl.isNullOrBlank() && isAllowedNextDnsUrl(savedUrl)) {
                savedUrl
            } else {
                BASE_URL
            }
            webView.loadUrl(startUrl)
        }
    }

    private fun suspendWebSessionForBackground() {
        biometricCancelSignal?.cancel()
        biometricCancelSignal = null
        isAuthInProgress = false

        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.onPause()
            webView.pauseTimers()
            webView.settings.blockNetworkLoads = true
        }
        CookieManager.getInstance().flush()
    }

    private fun ensureHardwareKey() {
        try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (!keyStore.containsAlias(KEYSTORE_ALIAS)) {
                val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build()
                keyGen.init(spec)
                keyGen.generateKey()
            }
        } catch (_: Exception) {
        }
    }

    private fun getSecretKey(): SecretKey? {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        } catch (_: Exception) {
            null
        }
    }

    private fun encryptString(plainText: String?): String? {
        if (plainText.isNullOrEmpty()) return null
        return try {
            val key = getSecretKey() ?: return null
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
            Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    private fun decryptString(encoded: String?): String? {
        if (encoded.isNullOrEmpty()) return null
        return try {
            val key = getSecretKey() ?: return null
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 13) return null
            val iv = combined.copyOfRange(0, 12)
            val cipherBytes = combined.copyOfRange(12, combined.size)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun saveEncryptedPref(key: String, value: String?) {
        val encrypted = encryptString(value)
        if (encrypted != null) {
            prefs.edit().putString(key, encrypted).apply()
        } else {
            prefs.edit().remove(key).apply()
        }
    }

    private fun getSavedProfiles(): MutableList<String> {
        val raw = decryptString(prefs.getString(KEY_ENC_SAVED_PROFILES, null)) ?: return mutableListOf()
        return raw.split(",")
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.matches(Regex("^[a-z0-9]{6}$")) }
            .distinct()
            .toMutableList()
    }

    private fun recordProfileId(id: String) {
        val clean = id.trim().lowercase(Locale.US)
        if (!clean.matches(Regex("^[a-z0-9]{6}$"))) return
        val list = getSavedProfiles()
        list.remove(clean)
        list.add(0, clean)
        val trimmed = list.take(10)
        saveEncryptedPref(KEY_ENC_SAVED_PROFILES, trimmed.joinToString(","))
    }

    private fun removeSavedProfileId(id: String) {
        val clean = id.trim().lowercase(Locale.US)
        val list = getSavedProfiles()
        list.remove(clean)
        saveEncryptedPref(KEY_ENC_SAVED_PROFILES, list.joinToString(","))
    }

    private fun isBiometricLockEnabled(): Boolean {
        return prefs.getBoolean(KEY_BIOMETRIC_ENABLED, true)
    }

    private fun showLockScreen(autoPrompt: Boolean) {
        isUnlocked = false
        suspendWebSessionForBackground()
        lockOverlay.visibility = View.VISIBLE
        if (autoPrompt) {
            mainHandler.postDelayed({ triggerBiometricPrompt() }, 180)
        }
    }

    private fun triggerBiometricPrompt() {
        if (isUnlocked || isAuthInProgress) return

        val bm = getSystemService(BiometricManager::class.java)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

        val canAuth = bm?.canAuthenticate(authenticators) ?: BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            unlockPortal()
            return
        }

        isAuthInProgress = true
        lockStatusText.text = "Verify fingerprint or device PIN to unlock"
        biometricCancelSignal = CancellationSignal()

        val prompt = BiometricPrompt.Builder(this)
            .setTitle("NextDNS Portal Locked")
            .setSubtitle("Hardware-encrypted session & DNS controls")
            .setAllowedAuthenticators(authenticators)
            .build()

        prompt.authenticate(
            biometricCancelSignal!!,
            mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    isAuthInProgress = false
                    unlockPortal()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    isAuthInProgress = false
                    lockStatusText.text = errString?.toString() ?: "Authentication canceled. Tap Unlock."
                }

                override fun onAuthenticationFailed() {
                    lockStatusText.text = "Fingerprint not recognized. Try again."
                }
            }
        )
    }

    private fun unlockPortal() {
        isUnlocked = true
        isAuthInProgress = false
        lockOverlay.visibility = View.GONE
        startForegroundWebSession()
    }

    private fun buildUi() {
        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#090D16"))
        }

        mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090D16"))
        }

        rootContainer.setOnApplyWindowInsetsListener { v, insets ->
            val sysBars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.ime()
            )
            v.setPadding(sysBars.left, sysBars.top, sysBars.right, sysBars.bottom)
            insets
        }

        // --- TOP COMMAND BAR ---
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0D1320"))
            setPadding(dp(12), dp(9), dp(10), dp(9))
        }

        val brandDot = TextView(this).apply {
            text = "●"
            textSize = 11f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(0, 0, dp(5), 0)
        }

        val titleText = TextView(this).apply {
            text = "NextDNS"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, dp(8), 0)
            setOnClickListener {
                if (isUnlocked) {
                    activeTabSlug = ""
                    updateTabHighlight()
                    webView.loadUrl(BASE_URL)
                }
            }
        }

        profileChip = TextView(this).apply {
            textSize = 11f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.parseColor("#7DD3FC"))
            background = pillDrawable("#172554", "#2563EB", 10)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener {
                if (!isUnlocked) return@setOnClickListener
                if (detectedProfileId != null) {
                    showProfileSwitcherDialog()
                } else {
                    promptManualProfileId()
                }
            }
            setOnLongClickListener {
                if (isUnlocked) promptManualProfileId()
                true
            }
        }
        updateProfileChip()

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        val quickAddBtn = createTopAction("+ Rule", "#064E3B", "#10B981") {
            if (isUnlocked) showQuickDomainDialog()
        }

        val dnsBtn = createTopAction("DNS", "#1E293B", "#334155") {
            if (!isUnlocked) return@createTopAction
            val id = detectedProfileId
            if (id != null) {
                copySensitiveText("NextDNS Hostname", "$id.dns.nextdns.io")
                Toast.makeText(this, "Copied $id.dns.nextdns.io", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Select a profile first to copy DNS host", Toast.LENGTH_SHORT).show()
            }
            openPrivateDnsSettings()
        }

        val vaultBtn = createTopAction("Vault", "#1E293B", "#334155") {
            if (isUnlocked) showVaultDialog()
        }

        val reloadBtn = createTopAction("↻", "#1E293B", "#334155") {
            if (isUnlocked) webView.reload()
        }

        topBar.addView(brandDot)
        topBar.addView(titleText)
        topBar.addView(profileChip)
        topBar.addView(spacer)
        topBar.addView(quickAddBtn)
        topBar.addView(marginLeft(dnsBtn, 5))
        topBar.addView(marginLeft(vaultBtn, 5))
        topBar.addView(marginLeft(reloadBtn, 5))

        val topDivider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(Color.parseColor("#1E293B"))
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
            max = 100
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
        }

        val webContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#090D16"))
        }

        toggleHudBtn = TextView(this).apply {
            text = "▲"
            textSize = 11f
            setTextColor(Color.parseColor("#CBD5E1"))
            background = pillDrawable("#D90D1320", "#334155", 10)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(0, 0, dp(10), dp(10))
            }
            layoutParams = lp
            setOnClickListener { toggleHud() }
        }

        webContainer.addView(webView)
        webContainer.addView(toggleHudBtn)

        // --- TWO-TIER BOTTOM NAVIGATION DOCK ---
        bottomDockContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1320"))
        }

        val bottomDivider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(Color.parseColor("#1E293B"))
        }

        bottomScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(8), dp(7), dp(8), dp(5))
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

        tabButtons.clear()
        for ((label, slug) in tabs) {
            val tabBtn = TextView(this).apply {
                text = label
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    if (isUnlocked) navigateToProfileSection(slug)
                }
            }
            tabButtons[slug] = tabBtn
            navRow.addView(marginRight(tabBtn, 6))
        }
        updateTabHighlight()
        bottomScroll.addView(navRow)

        val utilityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(8), dp(7))
        }

        val backPageBtn = createUtilityPill("◀ Back", "#1E293B", "#334155", "#CBD5E1") {
            if (!isUnlocked) return@createUtilityPill
            if (webView.canGoBack()) {
                webView.goBack()
            } else {
                Toast.makeText(this, "At first page", Toast.LENGTH_SHORT).show()
            }
        }

        desktopBtn = TextView(this).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                if (!isUnlocked) return@setOnClickListener
                isDesktopMode = !isDesktopMode
                prefs.edit().putBoolean(KEY_DESKTOP, isDesktopMode).apply()
                applyDesktopMode()
                updateDesktopButton()
                webView.reload()
            }
        }
        updateDesktopButton()

        lockToggleBtn = TextView(this).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                val next = !isBiometricLockEnabled()
                prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, next).apply()
                updateLockToggleButton()
                Toast.makeText(
                    this@MainActivity,
                    if (next) "Fingerprint Lock Enabled" else "Fingerprint Lock Disabled",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        updateLockToggleButton()

        val utilSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        val scrollTopBtn = createUtilityPill("↑ Top", "#1E293B", "#334155", "#CBD5E1") {
            if (isUnlocked) {
                webView.evaluateJavascript("window.scrollTo({top: 0, behavior: 'smooth'});", null)
            }
        }

        utilityRow.addView(marginRight(backPageBtn, 6))
        utilityRow.addView(marginRight(desktopBtn, 6))
        utilityRow.addView(lockToggleBtn)
        utilityRow.addView(utilSpacer)
        utilityRow.addView(scrollTopBtn)

        bottomDockContainer.addView(bottomDivider)
        bottomDockContainer.addView(bottomScroll)
        bottomDockContainer.addView(utilityRow)

        mainLayout.addView(topBar)
        mainLayout.addView(topDivider)
        mainLayout.addView(progressBar)
        mainLayout.addView(webContainer)
        mainLayout.addView(bottomDockContainer)

        // --- LOCK SCREEN OVERLAY ---
        lockOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#090D16"))
            setPadding(dp(28), dp(28), dp(28), dp(28))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
        }

        val shieldBadge = TextView(this).apply {
            text = "🛡️"
            textSize = 44f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }

        val lockTitle = TextView(this).apply {
            text = "NextDNS Portal Locked"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }

        lockStatusText = TextView(this).apply {
            text = "Verify fingerprint or device PIN to unlock"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(24))
        }

        val unlockBtn = Button(this).apply {
            text = "Unlock with Fingerprint"
            setTextColor(Color.WHITE)
            background = pillDrawable("#2563EB", "#3B82F6", 12)
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setOnClickListener { triggerBiometricPrompt() }
        }

        lockOverlay.addView(shieldBadge)
        lockOverlay.addView(lockTitle)
        lockOverlay.addView(lockStatusText)
        lockOverlay.addView(unlockBtn)

        rootContainer.addView(mainLayout)
        rootContainer.addView(lockOverlay)
        setContentView(rootContainer)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, false)

        webView.addJavascriptInterface(NextDnsBridge(), "AndroidPortal")

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            blockNetworkLoads = true
        }
        applyDesktopMode()

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase(Locale.US) ?: return true
                val host = uri.host?.lowercase(Locale.US) ?: ""

                if (scheme != "https") {
                    Toast.makeText(this@MainActivity, "Blocked non-HTTPS request", Toast.LENGTH_SHORT).show()
                    return true
                }

                if (host == "my.nextdns.io" || host.endsWith(".nextdns.io") ||
                    host == "appleid.apple.com" || host == "accounts.google.com"
                ) {
                    return false
                }

                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    true
                } catch (_: Exception) {
                    true
                }
            }

            override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                handler?.cancel()
                Toast.makeText(
                    this@MainActivity,
                    "SSL Certificate error — connection blocked for security",
                    Toast.LENGTH_LONG
                ).show()
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                progressBar.visibility = View.VISIBLE
                captureProfileFromUrl(url)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                captureProfileFromUrl(url)
                if (isDesktopMode) {
                    injectDesktopViewport()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progressBar.visibility = View.GONE
                CookieManager.getInstance().flush()
                captureProfileFromUrl(url)
                injectSpaRouteHook()
                if (isDesktopMode) {
                    injectDesktopViewport()
                }
                injectAutoFillIfLoginPage(url)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.progress = newProgress
                if (newProgress >= 100) progressBar.visibility = View.GONE
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                return try {
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    startActivityForResult(intent, REQUEST_FILE_CHOOSER)
                    true
                } catch (_: Exception) {
                    this@MainActivity.filePathCallback = null
                    false
                }
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            if (!isAllowedNextDnsUrl(url)) return@setDownloadListener
            try {
                val request = DownloadManager.Request(Uri.parse(url)).apply {
                    setMimeType(mimetype)
                    val cookies = CookieManager.getInstance().getCookie(url)
                    if (!cookies.isNullOrEmpty()) addRequestHeader("Cookie", cookies)
                    addRequestHeader("User-Agent", userAgent)
                    val fileName = URLUtil.guessFileName(url, contentDisposition, mimetype)
                    setTitle(fileName)
                    setDescription("Downloading NextDNS file")
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                }
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
                Toast.makeText(this, "Downloading to Downloads folder...", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this, "Download failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun isAllowedNextDnsUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return try {
            val parsed = Uri.parse(url)
            val scheme = parsed.scheme?.lowercase(Locale.US)
            val host = parsed.host?.lowercase(Locale.US) ?: ""
            scheme == "https" && (host == "my.nextdns.io" || host.endsWith(".nextdns.io"))
        } catch (_: Exception) {
            false
        }
    }

    inner class NextDnsBridge {
        @JavascriptInterface
        fun onUrlChanged(href: String?) {
            if (!isUnlocked) return
            mainHandler.post {
                captureProfileFromUrl(href)
                if (isDesktopMode) {
                    injectDesktopViewport()
                }
            }
        }
    }

    private fun injectSpaRouteHook() {
        val js = """
            (function() {
                if (window.location.origin !== 'https://my.nextdns.io') return;
                if (window.__nextDnsPortalHooked) return;
                window.__nextDnsPortalHooked = true;
                var notify = function() {
                    try { AndroidPortal.onUrlChanged(window.location.href); } catch(e) {}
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
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun injectDesktopViewport() {
        val js = """
            (function() {
                var meta = document.querySelector('meta[name="viewport"]');
                if (!meta) {
                    meta = document.createElement('meta');
                    meta.name = 'viewport';
                    document.head.appendChild(meta);
                }
                meta.setAttribute('content', 'width=1150, initial-scale=0.35, maximum-scale=5.0, user-scalable=yes');
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun captureProfileFromUrl(url: String?) {
        if (url.isNullOrBlank()) return
        try {
            val uri = Uri.parse(url)
            if (uri.scheme?.lowercase(Locale.US) != "https") return
            if (uri.host != "my.nextdns.io") return
            val path = uri.path ?: return

            if (!path.startsWith("/login") && !path.startsWith("/signup")) {
                saveEncryptedPref(KEY_ENC_LAST_URL, url)
            }

            if (path == "/" || path.isEmpty()) {
                activeTabSlug = ""
                updateTabHighlight()
                return
            }

            val matcher = profilePattern.matcher(path)
            if (matcher.find()) {
                val id = matcher.group(1)?.lowercase(Locale.US)
                val section = matcher.group(2)?.lowercase(Locale.US) ?: "setup"
                if (!id.isNullOrBlank() && id != "signin" && id != "signup") {
                    recordProfileId(id)
                    if (id != detectedProfileId) {
                        detectedProfileId = id
                        saveEncryptedPref(KEY_ENC_PROFILE_ID, id)
                    }
                    activeTabSlug = section
                    updateTabHighlight()
                    updateProfileChip()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun navigateToProfileSection(slug: String) {
        activeTabSlug = slug
        updateTabHighlight()

        if (slug.isEmpty()) {
            webView.loadUrl(BASE_URL)
            return
        }

        val id = detectedProfileId
        if (id == null) {
            Toast.makeText(
                this,
                "Select a profile first (or tap 'Set ID' at top)",
                Toast.LENGTH_SHORT
            ).show()
            webView.loadUrl(BASE_URL)
            return
        }

        val targetUrl = "https://my.nextdns.io/$id/$slug"
        val currentUrl = webView.url ?: ""

        if (currentUrl.startsWith("https://my.nextdns.io/$id")) {
            val js = """
                (function() {
                    var targetPath = '/$id/$slug';
                    var link = document.querySelector('a[href="' + targetPath + '"]');
                    if (link) {
                        link.click();
                        return 'clicked';
                    }
                    window.location.assign('https://my.nextdns.io' + targetPath);
                    return 'assigned';
                })();
            """.trimIndent()
            webView.evaluateJavascript(js, null)
        } else {
            webView.loadUrl(targetUrl)
        }
    }

    private fun updateTabHighlight() {
        for ((slug, btn) in tabButtons) {
            val isSelected = slug == activeTabSlug
            if (isSelected) {
                btn.setTextColor(Color.WHITE)
                btn.background = pillDrawable("#2563EB", "#60A5FA", 10)
            } else {
                btn.setTextColor(Color.parseColor("#CBD5E1"))
                btn.background = pillDrawable("#1E293B", "#334155", 10)
            }
        }
    }

    private fun showProfileSwitcherDialog() {
        val saved = getSavedProfiles()
        val current = detectedProfileId
        if (current != null && !saved.contains(current)) {
            saved.add(0, current)
        }

        val labels = saved.map { id ->
            if (id == current) "$id   (Active)" else id
        }.toMutableList()
        labels.add("+ Enter / Paste New Profile ID")

        AlertDialog.Builder(this)
            .setTitle("Switch NextDNS Profile")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == saved.size) {
                    promptManualProfileId()
                } else {
                    val chosen = saved[which]
                    detectedProfileId = chosen
                    recordProfileId(chosen)
                    saveEncryptedPref(KEY_ENC_PROFILE_ID, chosen)
                    updateProfileChip()
                    val destSlug = if (activeTabSlug.isNotEmpty()) activeTabSlug else "setup"
                    webView.loadUrl("https://my.nextdns.io/$chosen/$destSlug")
                }
            }
            .setNeutralButton("Copy Active ID") { _, _ ->
                current?.let {
                    copySensitiveText("NextDNS Profile ID", it)
                    Toast.makeText(this, "Copied Profile ID: $it", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun promptManualProfileId() {
        val input = EditText(this).apply {
            hint = "6-character ID (e.g. a1b2c3)"
            setText(detectedProfileId ?: "")
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Set NextDNS Profile ID")
            .setMessage("Enter the 6-character ID from my.nextdns.io/<id>:")
            .setView(input)
            .setPositiveButton("Save & Open") { _, _ ->
                val clean = input.text.toString().trim().lowercase(Locale.US)
                if (clean.matches(Regex("^[a-z0-9]{6}$"))) {
                    detectedProfileId = clean
                    recordProfileId(clean)
                    saveEncryptedPref(KEY_ENC_PROFILE_ID, clean)
                    updateProfileChip()
                    webView.loadUrl("https://my.nextdns.io/$clean/setup")
                } else {
                    Toast.makeText(this, "Enter a valid 6-character ID", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Remove Saved") { _, _ ->
                detectedProfileId?.let { removeSavedProfileId(it) }
                val remaining = getSavedProfiles()
                detectedProfileId = remaining.firstOrNull()
                saveEncryptedPref(KEY_ENC_PROFILE_ID, detectedProfileId)
                updateProfileChip()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showQuickDomainDialog() {
        val id = detectedProfileId
        if (id == null) {
            Toast.makeText(this, "Select a profile first", Toast.LENGTH_SHORT).show()
            return
        }
        val input = EditText(this).apply {
            hint = "e.g. ads.example.com"
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Quick Domain Rule ($id)")
            .setMessage("Enter a domain to add to Denylist or Allowlist:")
            .setView(input)
            .setPositiveButton("Block (Denylist)") { _, _ ->
                val domain = input.text.toString().trim().lowercase(Locale.US)
                if (domain.isNotEmpty()) submitDomainToList(id, "denylist", domain)
            }
            .setNeutralButton("Allow (Allowlist)") { _, _ ->
                val domain = input.text.toString().trim().lowercase(Locale.US)
                if (domain.isNotEmpty()) submitDomainToList(id, "allowlist", domain)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun submitDomainToList(profileId: String, listSlug: String, domain: String) {
        activeTabSlug = listSlug
        updateTabHighlight()
        webView.loadUrl("https://my.nextdns.io/$profileId/$listSlug")
        val domainB64 = Base64.encodeToString(domain.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        mainHandler.postDelayed({
            if (!isUnlocked) return@postDelayed
            val js = """
                (function() {
                    if (window.location.origin !== 'https://my.nextdns.io') return;
                    var domain = atob('$domainB64');
                    var inp = document.querySelector('input[type="text"], input:not([type])');
                    if (!inp) return;
                    var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                    setter.call(inp, domain);
                    inp.dispatchEvent(new Event('input', { bubbles: true }));
                    inp.dispatchEvent(new Event('change', { bubbles: true }));
                    setTimeout(function() {
                        var form = inp.closest('form');
                        if (form) {
                            form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
                        } else {
                            inp.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
                        }
                    }, 300);
                })();
            """.trimIndent()
            webView.evaluateJavascript(js, null)
            Toast.makeText(this, "Submitted $domain to $listSlug", Toast.LENGTH_SHORT).show()
        }, 1400)
    }

    private fun updateProfileChip() {
        val count = getSavedProfiles().size
        profileChip.text = if (detectedProfileId != null) {
            if (count > 1) "ID: $detectedProfileId ($count)" else "ID: $detectedProfileId"
        } else {
            "Set ID"
        }
    }

    private fun applyDesktopMode() {
        webView.settings.userAgentString = if (isDesktopMode) desktopUserAgent else mobileUserAgent
        webView.settings.useWideViewPort = true
        webView.settings.loadWithOverviewMode = true
    }

    private fun updateDesktopButton() {
        if (isDesktopMode) {
            desktopBtn.text = "🖥 Desktop: ON"
            desktopBtn.setTextColor(Color.WHITE)
            desktopBtn.background = pillDrawable("#2563EB", "#60A5FA", 8)
        } else {
            desktopBtn.text = "🖥 Desktop: OFF"
            desktopBtn.setTextColor(Color.parseColor("#94A3B8"))
            desktopBtn.background = pillDrawable("#1E293B", "#334155", 8)
        }
    }

    private fun updateLockToggleButton() {
        if (isBiometricLockEnabled()) {
            lockToggleBtn.text = "🔒 Lock: ON"
            lockToggleBtn.setTextColor(Color.parseColor("#A7F3D0"))
            lockToggleBtn.background = pillDrawable("#064E3B", "#10B981", 8)
        } else {
            lockToggleBtn.text = "🔓 Lock: OFF"
            lockToggleBtn.setTextColor(Color.parseColor("#94A3B8"))
            lockToggleBtn.background = pillDrawable("#1E293B", "#334155", 8)
        }
    }

    private fun toggleHud() {
        isHudCollapsed = !isHudCollapsed
        val vis = if (isHudCollapsed) View.GONE else View.VISIBLE
        topBar.visibility = vis
        bottomDockContainer.visibility = vis
        toggleHudBtn.text = if (isHudCollapsed) "▼" else "▲"
    }

    private fun showVaultDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(6))
        }

        val info = TextView(this).apply {
            text = "Encrypted with AndroidKeyStore AES-256-GCM. Sessions remain active via secure WebView cookies; credentials auto-fill if signed out."
            textSize = 12f
            setTextColor(Color.parseColor("#6B7280"))
            setPadding(0, 0, 0, dp(12))
        }

        val emailInput = EditText(this).apply {
            hint = "NextDNS Email"
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setText(decryptString(prefs.getString(KEY_ENC_EMAIL, null)) ?: "")
        }

        val passInput = EditText(this).apply {
            hint = "NextDNS Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(decryptString(prefs.getString(KEY_ENC_PASS, null)) ?: "")
        }

        container.addView(info)
        container.addView(emailInput)
        container.addView(passInput)

        AlertDialog.Builder(this)
            .setTitle("Encrypted Login Vault")
            .setView(container)
            .setPositiveButton("Save & Fill") { _, _ ->
                val e = emailInput.text.toString().trim()
                val p = passInput.text.toString()
                saveEncryptedPref(KEY_ENC_EMAIL, e)
                saveEncryptedPref(KEY_ENC_PASS, p)
                Toast.makeText(this, "Credentials encrypted in Keystore", Toast.LENGTH_SHORT).show()
                injectAutoFillIfLoginPage(webView.url)
            }
            .setNeutralButton("Clear Session") { _, _ ->
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                webView.clearCache(true)
                webView.clearHistory()
                prefs.edit().clear().apply()
                detectedProfileId = null
                activeTabSlug = ""
                updateTabHighlight()
                updateProfileChip()
                updateLockToggleButton()
                webView.loadUrl(BASE_URL)
                Toast.makeText(this, "Encrypted vault & session wiped", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun injectAutoFillIfLoginPage(url: String?) {
        if (!isUnlocked) return
        val currentUrl = url ?: return
        if (!currentUrl.startsWith("https://my.nextdns.io")) return
        val email = decryptString(prefs.getString(KEY_ENC_EMAIL, null)) ?: return
        val pass = decryptString(prefs.getString(KEY_ENC_PASS, null)) ?: return
        if (email.isEmpty() || pass.isEmpty()) return

        val emailB64 = Base64.encodeToString(email.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        val passB64 = Base64.encodeToString(pass.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)

        val js = """
            (function() {
                if (window.location.origin !== 'https://my.nextdns.io') return;
                var emailVal = atob('$emailB64');
                var passVal = atob('$passB64');
                var emailInput = document.querySelector('input[type="email"], input[name="email"]');
                var passInput = document.querySelector('input[type="password"]');
                if (!emailInput || !passInput) return;
                function setNativeValue(el, value) {
                    var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                    setter.call(el, value);
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                }
                if (!emailInput.value) setNativeValue(emailInput, emailVal);
                if (!passInput.value) setNativeValue(passInput, passVal);
            })();
        """.trimIndent()

        webView.evaluateJavascript(js, null)
    }

    private fun copySensitiveText(label: String, text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        clipboard.setPrimaryClip(clip)
    }

    private fun openPrivateDnsSettings() {
        val intents = listOf(
            Intent("android.settings.PRIVATE_DNS_SETTINGS"),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
    }

    private fun createTopAction(label: String, fillHex: String, strokeHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F8FAFC"))
            background = pillDrawable(fillHex, strokeHex, 8)
            setPadding(dp(9), dp(5), dp(9), dp(5))
            setOnClickListener { onClick() }
        }
    }

    private fun createUtilityPill(
        label: String,
        fillHex: String,
        strokeHex: String,
        textHex: String,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(textHex))
            background = pillDrawable(fillHex, strokeHex, 8)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener { onClick() }
        }
    }

    private fun pillDrawable(fillHex: String, strokeHex: String, radiusDp: Int = 8): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun marginLeft(view: View, leftDp: Int): View {
        view.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(leftDp), 0, 0, 0) }
        return view
    }

    private fun marginRight(view: View, rightDp: Int): View {
        view.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, dp(rightDp), 0) }
        return view
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_FILE_CHOOSER) {
            val results = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            filePathCallback?.onReceiveValue(results)
            filePathCallback = null
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            handleBackAction()
        } else {
            super.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        if (isUnlocked) {
            startForegroundWebSession()
        } else if (isBiometricLockEnabled()) {
            showLockScreen(autoPrompt = true)
        } else {
            unlockPortal()
        }
    }

    override fun onPause() {
        super.onPause()
        suspendWebSessionForBackground()
    }

    override fun onStop() {
        super.onStop()
        suspendWebSessionForBackground()
        if (isBiometricLockEnabled()) {
            isUnlocked = false
            lockOverlay.visibility = View.VISIBLE
        }
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && backCallback != null) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback!!)
        }
        biometricCancelSignal?.cancel()
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
        super.onDestroy()
    }
}
