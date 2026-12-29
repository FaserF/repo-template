// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.session.MediaSession
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class PwaHostActivity : AppCompatActivity() {
    private lateinit var rootContainer: FrameLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var progressBar: ProgressBar
    private var webView: WebView? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var activePwa: InstalledPwa? = null
    private var mediaSession: MediaSession? = null

    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingPermissionRequest: PermissionRequest? = null
    private var pendingGeoOrigin: String? = null
    private var pendingGeoCallback: GeolocationPermissions.Callback? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val callback = pendingFileCallback ?: return@registerForActivityResult
        pendingFileCallback = null
        callback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
    }

    private val runtimePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        pendingPermissionRequest?.let { req ->
            pendingPermissionRequest = null
            val grantedResources = req.resources.filter { res ->
                (res == PermissionRequest.RESOURCE_AUDIO_CAPTURE && grants[Manifest.permission.RECORD_AUDIO] == true) ||
                    (res == PermissionRequest.RESOURCE_VIDEO_CAPTURE && grants[Manifest.permission.CAMERA] == true)
            }
            if (grantedResources.isNotEmpty()) req.grant(grantedResources.toTypedArray()) else req.deny()
        }
        pendingGeoCallback?.let { cb ->
            val origin = pendingGeoOrigin.orEmpty()
            pendingGeoCallback = null
            pendingGeoOrigin = null
            val ok = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            cb.invoke(origin, ok, false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        PwaRegistryStore.ensureLoaded(applicationContext)
        PwaJsBridge.ensureNotificationChannel(applicationContext)

        val pwa = resolvePwaFromIntent(intent) ?: run {
            Log.w(TAG, "No PWA ID or start URL provided to PwaHostActivity")
            finish()
            return
        }
        activePwa = pwa
        applySystemBarsAndTaskCard(pwa)
        buildContentView(pwa)
        if (pwa.mediaBridgeEnabled) {
            mediaSession = PwaWebViewHelper.createMediaSession(this, pwa, ::dispatchMediaAction)
        }
        setupBackNavigation()
        webView?.loadUrl(pwa.startUrl)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val pwa = resolvePwaFromIntent(intent) ?: return
        activePwa = pwa
        applySystemBarsAndTaskCard(pwa)
        webView?.loadUrl(pwa.startUrl)
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        activePwa?.let { PwaNotificationCounts.clear(it.id) }
        mediaSession?.isActive = activePwa?.mediaBridgeEnabled == true
    }

    override fun onPause() {
        webView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        hideCustomView()
        activePwa?.let { PwaMediaBus.clearFor(it.id) }
        mediaSession?.run { isActive = false; release() }
        mediaSession = null
        webView?.apply {
            stopLoading()
            removeJavascriptInterface(PwaJsBridge.JS_INTERFACE_NAME)
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        webView = null
        super.onDestroy()
    }

    private fun resolvePwaFromIntent(intent: Intent?): InstalledPwa? {
        val data = intent?.data
        val deepLinkId = if (data?.scheme == DEEP_LINK_SCHEME && data.host == DEEP_LINK_HOST) {
            data.getQueryParameter("id")
        } else {
            null
        }
        val pwaId = intent?.getStringExtra(EXTRA_PWA_ID)?.takeIf { it.isNotBlank() } ?: deepLinkId
        if (!pwaId.isNullOrBlank()) {
            PwaRegistryStore.getById(applicationContext, pwaId)?.let { return it }
        }
        val rawUrl = intent?.getStringExtra(EXTRA_START_URL)?.takeIf { it.isNotBlank() } ?: return null
        val normalized = runCatching { PwaManifestFetcher.normalizeUrl(rawUrl) }.getOrNull() ?: return null
        val derivedId = PwaManifestFetcher.pwaIdFromUrl(normalized)
        val host = Uri.parse(normalized).host.orEmpty().ifBlank { "Web App" }
        return PwaRegistryStore.getById(applicationContext, derivedId) ?: InstalledPwa(
            id = derivedId,
            name = host,
            shortName = host,
            startUrl = normalized,
            scopeUrl = "${Uri.parse(normalized).scheme}://${Uri.parse(normalized).authority}/",
        )
    }

    private fun applySystemBarsAndTaskCard(pwa: InstalledPwa) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val themeColor = PwaWebViewHelper.parseColorOrDefault(pwa.themeColorHex, DEFAULT_THEME_COLOR)
        val isLight = PwaWebViewHelper.isLightColor(themeColor)
        @Suppress("DEPRECATION")
        window.statusBarColor = themeColor
        @Suppress("DEPRECATION")
        window.navigationBarColor = PwaWebViewHelper.parseColorOrDefault(pwa.backgroundColorHex, themeColor)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = isLight
            isAppearanceLightNavigationBars = isLight
        }
        val taskDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityManager.TaskDescription.Builder()
                .setLabel(pwa.name)
                .setPrimaryColor(themeColor)
                .build()
        } else {
            val iconBitmap = PwaRegistryStore.loadIconBitmap(pwa) ?: PwaRegistryStore.createFallbackIcon(pwa)
            @Suppress("DEPRECATION")
            ActivityManager.TaskDescription(pwa.name, iconBitmap, themeColor)
        }
        setTaskDescription(taskDesc)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildContentView(pwa: InstalledPwa) {
        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(PwaWebViewHelper.parseColorOrDefault(pwa.backgroundColorHex, Color.BLACK))
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (3 * resources.displayMetrics.density).toInt(),
                Gravity.TOP,
            )
        }
        val web = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            PwaWebViewHelper.configureHardenedSettings(this)
            addJavascriptInterface(
                PwaJsBridge(
                    context = applicationContext,
                    pwaId = pwa.id,
                    appName = pwa.name,
                    getNotificationsEnabled = { activePwa?.notificationsEnabled ?: pwa.notificationsEnabled },
                    getMediaBridgeEnabled = { activePwa?.mediaBridgeEnabled ?: pwa.mediaBridgeEnabled },
                    onMediaUpdated = { state -> runOnUiThread { PwaWebViewHelper.updateMediaSession(mediaSession, state) } },
                ),
                PwaJsBridge.JS_INTERFACE_NAME,
            )
            webViewClient = PwaWebViewHelper.createWebViewClient(this@PwaHostActivity, pwa, progressBar) {
                updateBackCallbackEnabled()
            }
            webChromeClient = createWebChromeClient()
            setDownloadListener { url, ua, disp, mime, _ ->
                PwaWebViewHelper.enqueueDownload(this@PwaHostActivity, url, ua, disp, mime)
            }
        }
        webView = web
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        fullscreenContainer = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        rootContainer.addView(web)
        rootContainer.addView(progressBar)
        rootContainer.addView(fullscreenContainer)
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            if (fullscreenContainer.visibility == View.VISIBLE) view.setPadding(0, 0, 0, 0)
            else view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(rootContainer)
    }

    private fun createWebChromeClient(): WebChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            progressBar.progress = newProgress
            progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
        }

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (customView != null) {
                callback?.onCustomViewHidden()
                return
            }
            customView = view
            customViewCallback = callback
            fullscreenContainer.addView(view)
            fullscreenContainer.visibility = View.VISIBLE
            webView?.visibility = View.GONE
            updateBackCallbackEnabled()
            WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        }

        override fun onHideCustomView() = hideCustomView()

        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: FileChooserParams?,
        ): Boolean {
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = filePathCallback
            val chooserIntent = fileChooserParams?.createIntent() ?: return false
            return runCatching { fileChooserLauncher.launch(chooserIntent); true }
                .onFailure { pendingFileCallback = null }
                .getOrDefault(false)
        }

        override fun onPermissionRequest(request: PermissionRequest?) {
            val req = request ?: return
            val needed = mutableListOf<String>()
            val immediate = mutableListOf<String>()
            req.resources.forEach { res ->
                when (res) {
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                        if (isGranted(Manifest.permission.RECORD_AUDIO)) immediate += res else needed += Manifest.permission.RECORD_AUDIO
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE ->
                        if (isGranted(Manifest.permission.CAMERA)) immediate += res else needed += Manifest.permission.CAMERA
                }
            }
            if (needed.isEmpty()) {
                if (immediate.isNotEmpty()) req.grant(immediate.toTypedArray()) else req.deny()
            } else {
                pendingPermissionRequest = req
                runtimePermissionLauncher.launch(needed.toTypedArray())
            }
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
            val safeOrigin = origin ?: return
            val cb = callback ?: return
            if (isGranted(Manifest.permission.ACCESS_FINE_LOCATION) || isGranted(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                cb.invoke(safeOrigin, true, false)
            } else {
                pendingGeoOrigin = safeOrigin
                pendingGeoCallback = cb
                runtimePermissionLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            }
        }
    }

    private fun hideCustomView() {
        val view = customView ?: return
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        webView?.visibility = View.VISIBLE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        updateBackCallbackEnabled()
        WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
    }

    private fun dispatchMediaAction(action: String) {
        webView?.evaluateJavascript("window.__faserfPwaMediaAction && window.__faserfPwaMediaAction('$action');", null)
    }

    private var backCallback: OnBackPressedCallback? = null

    private fun updateBackCallbackEnabled() {
        backCallback?.isEnabled = customView != null || webView?.canGoBack() == true
    }

    private fun setupBackNavigation() {
        val cb = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> hideCustomView()
                    webView?.canGoBack() == true -> {
                        webView?.goBack()
                        updateBackCallbackEnabled()
                    }
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        }
        backCallback = cb
        onBackPressedDispatcher.addCallback(this, cb)
        updateBackCallbackEnabled()
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "PwaHostActivity"
        private const val DEFAULT_THEME_COLOR = 0xFF101828.toInt()
        const val EXTRA_PWA_ID = "de.faserf.pwaengine.extra.PWA_ID"
        const val EXTRA_START_URL = "de.faserf.pwaengine.extra.START_URL"
        const val DEEP_LINK_SCHEME = "faserf-pwa"
        const val DEEP_LINK_HOST = "open"
    }
}
