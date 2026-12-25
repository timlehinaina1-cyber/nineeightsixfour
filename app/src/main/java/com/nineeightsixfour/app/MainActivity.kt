package com.nineeightsixfour.app

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.nineeightsixfour.app.adblock.AdBlocker
import com.nineeightsixfour.app.sniffer.DetectedMedia
import com.nineeightsixfour.app.sniffer.MediaProbe
import com.nineeightsixfour.app.sniffer.MediaSniffer
import com.nineeightsixfour.app.sniffer.SnifferJsBridge
import com.nineeightsixfour.app.storage.BrowserStorage
import com.nineeightsixfour.app.ui.ClipTrimmerSheet
import com.nineeightsixfour.app.ui.DetectedVideosSheetContent
import com.nineeightsixfour.app.ui.LibrarySheetContent
import com.nineeightsixfour.app.ui.theme.ObsidianColors
import com.nineeightsixfour.app.ui.theme.ObsidianHaloTheme
import com.nineeightsixfour.app.ui.theme.ObsidianTextStyles
import com.nineeightsixfour.app.ui.theme.haloGlow
import kotlinx.coroutines.launch
import java.net.URI
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference

class MainActivity : ComponentActivity() {

    private var sharedInitialUrl: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        sharedInitialUrl = extractUrlFromIntent(intent)

        setContent {
            ObsidianHaloTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = ObsidianColors.Background
                ) {
                    BrowserApp(initialUrl = sharedInitialUrl ?: "https://www.google.com")
                }
            }
        }
    }

    private fun extractUrlFromIntent(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
        return Regex("""https?://\S+""").find(text)?.value
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserApp(initialUrl: String) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val storage = remember { BrowserStorage(context) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var addressInput by remember { mutableStateOf(initialUrl) }
    var currentPageUrl by remember { mutableStateOf(initialUrl) }
    var currentPageTitle by remember { mutableStateOf("nineeightsixfour") }
    var loadProgress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var urlFieldFocused by remember { mutableStateOf(false) }

    // Thread-safe refs for WebView IO thread (shouldInterceptRequest) & JS bridge thread
    val pageUrlRef = remember { AtomicReference(initialUrl) }
    val pageTitleRef = remember { AtomicReference("nineeightsixfour") }
    val lastTopLevelUrlRef = remember { AtomicReference(initialUrl.substringBefore('#')) }
    val userInitiatedNavHostRef = remember { AtomicReference<String?>(null) }
    val allowedRedirectHosts = remember { Collections.synchronizedSet(HashSet<String>()) }

    var adBlockEnabled by remember { mutableStateOf(true) }
    var blockedCount by remember { mutableIntStateOf(0) }
    val adBlockEnabledRef = rememberUpdatedState(adBlockEnabled)

    var bookmarks by remember { mutableStateOf(storage.getBookmarks()) }
    var history by remember { mutableStateOf(storage.getHistory()) }
    var showLibrarySheet by remember { mutableStateOf(false) }
    var libraryTab by remember { mutableIntStateOf(0) } // 0 = Bookmarks, 1 = History

    val isCurrentBookmarked = bookmarks.any { it.url == currentPageUrl }

    val detectedList = remember { mutableStateListOf<DetectedMedia>() }
    var showMediaListSheet by remember { mutableStateOf(false) }
    var selectedMediaForClip by remember { mutableStateOf<DetectedMedia?>(null) }

    fun addDetected(media: DetectedMedia) {
        if (detectedList.none { it.url == media.url }) {
            android.util.Log.d("NineEightSixFour", "Detected ${media.type}: ${media.url}")
            val isMasterLike = media.url.contains("master", ignoreCase = true) ||
                media.url.contains("token=", ignoreCase = true)
            if (isMasterLike || detectedList.isEmpty()) {
                detectedList.add(0, media)
            } else {
                // Keep master playlists ahead of individual variant playlists (e.g. index_1280x720.m3u8)
                val firstNonMaster = detectedList.indexOfFirst { existing ->
                    !existing.url.contains("master", ignoreCase = true) &&
                        !existing.url.contains("token=", ignoreCase = true)
                }
                if (firstNonMaster >= 0) {
                    detectedList.add(firstNonMaster, media)
                } else {
                    detectedList.add(media)
                }
            }
        }
    }

    fun resetDetectedForNewPage(newUrl: String) {
        val base = newUrl.substringBefore('#')
        val prev = lastTopLevelUrlRef.getAndSet(base)
        if (prev != base) {
            detectedList.clear()
            MediaProbe.resetCache()
        }
    }

    fun navigateTo(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        val target = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> "https://www.google.com/search?q=${android.net.Uri.encode(trimmed)}"
        }
        val targetHost = runCatching { URI(target).host?.lowercase() }.getOrNull()
        userInitiatedNavHostRef.set(targetHost)
        addressInput = target
        focusManager.clearFocus()
        webViewRef?.loadUrl(target)
    }

    BackHandler(enabled = canGoBack) {
        webViewRef?.let { wv ->
            if (wv.canGoBack()) {
                wv.goBack()
                canGoBack = wv.canGoBack()
            }
        }
    }

    val isSecureUrl = currentPageUrl.startsWith("https://", ignoreCase = true)

    Scaffold(
        containerColor = ObsidianColors.Background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianColors.SurfaceContainerLow)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Back button
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .alpha(if (canGoBack) 1f else 0.4f)
                            .clickable(enabled = canGoBack) { webViewRef?.goBack() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = ObsidianColors.OnSurface,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    // Pill URL / Search input with Bookmark Star toggle
                    val urlBorderColor = if (urlFieldFocused) {
                        ObsidianColors.Primary.copy(alpha = 0.6f)
                    } else {
                        ObsidianColors.OutlineVariant
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .let { mod ->
                                if (urlFieldFocused) {
                                    mod.haloGlow(alpha = 0.14f, spread = 8.dp, cornerRadius = 999.dp)
                                } else {
                                    mod
                                }
                            }
                            .clip(CircleShape)
                            .background(ObsidianColors.SurfaceContainerHigh)
                            .border(1.dp, urlBorderColor, CircleShape)
                            .padding(start = 11.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (isSecureUrl && !urlFieldFocused) Icons.Default.Lock else Icons.Default.Search,
                            contentDescription = null,
                            tint = ObsidianColors.OnSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )

                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (addressInput.isEmpty()) {
                                Text(
                                    text = "Enter URL or search...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ObsidianColors.OnSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            BasicTextField(
                                value = addressInput,
                                onValueChange = { addressInput = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    color = ObsidianColors.OnSurface
                                ),
                                cursorBrush = SolidColor(ObsidianColors.Primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { navigateTo(addressInput) }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { urlFieldFocused = it.isFocused }
                            )
                        }

                        // Bookmark Star toggle inside pill
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable {
                                    bookmarks = storage.toggleBookmark(currentPageUrl, currentPageTitle)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isCurrentBookmarked) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = if (isCurrentBookmarked) "Remove bookmark" else "Add bookmark",
                                tint = if (isCurrentBookmarked) ObsidianColors.Primary else ObsidianColors.OnSurfaceVariant,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }

                    // AdBlocker shield toggle with monochrome counter pill
                    Box(
                        modifier = Modifier.size(34.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable {
                                    adBlockEnabled = !adBlockEnabled
                                    webViewRef?.reload()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (adBlockEnabled) Icons.Filled.Shield else Icons.Outlined.Shield,
                                contentDescription = if (adBlockEnabled) "AdBlock On" else "AdBlock Off",
                                tint = if (adBlockEnabled) ObsidianColors.Primary else ObsidianColors.OnSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (adBlockEnabled && blockedCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 2.dp, y = (-2).dp)
                                    .clip(CircleShape)
                                    .background(ObsidianColors.Primary)
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (blockedCount > 99) "99+" else "$blockedCount",
                                    style = ObsidianTextStyles.MonoSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                                    color = ObsidianColors.OnPrimary
                                )
                            }
                        }
                    }

                    // Bookmarks & History sheet trigger
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable { showLibrarySheet = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bookmarks,
                            contentDescription = "Bookmarks & History",
                            tint = ObsidianColors.OnSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Reload button
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable { webViewRef?.reload() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Reload",
                            tint = ObsidianColors.OnSurface,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                // Hairline progress indicator or subtle bottom divider
                if (loadProgress in 1..99) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(ObsidianColors.SurfaceContainerHigh)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(loadProgress / 100f)
                                .background(ObsidianColors.Primary)
                        )
                    }
                } else {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = ObsidianColors.OutlineVariant
                    )
                }
            }
        },
        floatingActionButton = {
            if (detectedList.isNotEmpty()) {
                val countLabel = "${detectedList.size} video${if (detectedList.size > 1) "s" else ""}"
                Surface(
                    onClick = { showMediaListSheet = true },
                    shape = CircleShape,
                    color = ObsidianColors.Primary,
                    contentColor = ObsidianColors.OnPrimary,
                    modifier = Modifier
                        .navigationBarsPadding()
                        .haloGlow(alpha = 0.26f, spread = 14.dp, cornerRadius = 999.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VideoLibrary,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = countLabel,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(ObsidianColors.Background),
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(AndroidColor.BLACK)
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )

                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        loadWithOverviewMode = true
                        useWideViewPort = true
                        builtInZoomControls = true
                        displayZoomControls = false
                        setSupportMultipleWindows(true)
                        javaScriptCanOpenWindowsAutomatically = false
                        userAgentString = settings.userAgentString.replace("; wv", "")
                    }

                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)

                    val ua = settings.userAgentString
                    addJavascriptInterface(
                        SnifferJsBridge(
                            getPageUrl = { pageUrlRef.get() },
                            getPageTitle = { pageTitleRef.get() },
                            getUserAgent = { ua },
                            onDetected = { media -> post { addDetected(media) } }
                        ),
                        "NineEightSixFourBridge"
                    )

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            loadProgress = newProgress
                        }

                        override fun onReceivedTitle(view: WebView?, title: String?) {
                            if (!title.isNullOrBlank()) {
                                pageTitleRef.set(title)
                                currentPageTitle = title
                                val pageUrl = pageUrlRef.get()
                                if (pageUrl.startsWith("http")) {
                                    history = storage.addHistory(pageUrl, title)
                                }
                            }
                        }

                        override fun onCreateWindow(
                            view: WebView?,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: Message?
                        ): Boolean {
                            if (adBlockEnabledRef.value) {
                                post { blockedCount++ }
                                return false
                            }
                            return super.onCreateWindow(view, isDialog, isUserGesture, resultMsg)
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            if (!url.isNullOrBlank()) {
                                pageUrlRef.set(url)
                                currentPageUrl = url
                                if (!urlFieldFocused) addressInput = url
                                blockedCount = 0
                                resetDetectedForNewPage(url)
                            }
                            canGoBack = view?.canGoBack() == true
                            if (adBlockEnabledRef.value) {
                                view?.evaluateJavascript(AdBlocker.POPUP_DEFUSER_JS, null)
                            }
                        }

                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                            super.doUpdateVisitedHistory(view, url, isReload)
                            if (!url.isNullOrBlank()) {
                                val prevBase = lastTopLevelUrlRef.get()
                                val newBase = url.substringBefore('#')
                                pageUrlRef.set(url)
                                currentPageUrl = url
                                if (!urlFieldFocused) addressInput = url
                                if (prevBase != newBase) {
                                    resetDetectedForNewPage(url)
                                    view?.evaluateJavascript(MediaSniffer.INJECTED_SNIFFER_JS, null)
                                    view?.evaluateJavascript("window.__9864Rescan && window.__9864Rescan();", null)
                                    if (adBlockEnabledRef.value) {
                                        view?.evaluateJavascript(AdBlocker.POPUP_DEFUSER_JS, null)
                                    }
                                }
                            }
                            canGoBack = view?.canGoBack() == true
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (!url.isNullOrBlank()) {
                                pageUrlRef.set(url)
                                currentPageUrl = url
                                if (!urlFieldFocused) addressInput = url
                                val pageTitle = view?.title?.takeIf { it.isNotBlank() } ?: pageTitleRef.get()
                                pageTitleRef.set(pageTitle)
                                currentPageTitle = pageTitle
                                history = storage.addHistory(url, pageTitle)
                            }
                            canGoBack = view?.canGoBack() == true
                            view?.evaluateJavascript(MediaSniffer.INJECTED_SNIFFER_JS, null)
                            if (adBlockEnabledRef.value) {
                                view?.evaluateJavascript(AdBlocker.POPUP_DEFUSER_JS, null)
                            }
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val targetUrl = request?.url?.toString()
                            if (adBlockEnabledRef.value && !targetUrl.isNullOrBlank()) {
                                if (AdBlocker.shouldBlockNavigation(targetUrl)) {
                                    post { blockedCount++ }
                                    return true
                                }
                                if (request.isForMainFrame && AdBlocker.isCrossDomainRedirect(pageUrlRef.get(), targetUrl)) {
                                    val targetHost = runCatching { URI(targetUrl).host?.lowercase() }.getOrNull().orEmpty()
                                    val isUserAllowed = targetHost in allowedRedirectHosts ||
                                        (targetHost.isNotEmpty() && targetHost == userInitiatedNavHostRef.get())
                                    if (!isUserAllowed) {
                                        android.util.Log.d("NineEightSixFour", "Blocked cross-domain main-frame redirect: $targetUrl")
                                        post {
                                            blockedCount++
                                            val displayHost = targetHost.ifBlank { "external site" }
                                            scope.launch {
                                                snackbarHostState.currentSnackbarData?.dismiss()
                                                val res = snackbarHostState.showSnackbar(
                                                    message = "Blocked pop-up redirect to $displayHost",
                                                    actionLabel = "Allow",
                                                    duration = SnackbarDuration.Short
                                                )
                                                if (res == SnackbarResult.ActionPerformed) {
                                                    if (targetHost.isNotEmpty()) {
                                                        allowedRedirectHosts.add(targetHost)
                                                        userInitiatedNavHostRef.set(targetHost)
                                                    }
                                                    webViewRef?.loadUrl(targetUrl)
                                                }
                                            }
                                        }
                                        return true
                                    }
                                }
                            }
                            return false
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            if (request != null) {
                                if (adBlockEnabledRef.value && AdBlocker.shouldBlockRequest(request)) {
                                    post { blockedCount++ }
                                    return AdBlocker.emptyResponse()
                                }
                                val pageUrl = pageUrlRef.get()
                                val pageTitle = pageTitleRef.get()
                                val media = MediaSniffer.inspectRequest(
                                    request = request,
                                    pageUrl = pageUrl,
                                    pageTitle = pageTitle,
                                    userAgent = ua
                                )
                                if (media != null) {
                                    post { addDetected(media) }
                                } else if (MediaSniffer.shouldProbeRequest(request)) {
                                    val probeUrl = request.url?.toString()
                                    if (!probeUrl.isNullOrBlank()) {
                                        val headers = MediaSniffer.buildHeadersForRequest(
                                            request = request,
                                            pageUrl = pageUrl,
                                            userAgent = ua
                                        )
                                        MediaProbe.probeAsync(
                                            url = probeUrl,
                                            headers = headers,
                                            pageUrl = pageUrl,
                                            pageTitle = pageTitle
                                        ) { detected ->
                                            view?.post { addDetected(detected) }
                                        }
                                    }
                                }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }
                    }

                    webViewRef = this
                    loadUrl(initialUrl)
                }
            }
        )
    }

    // Bottom sheet: Bookmarks & History
    if (showLibrarySheet) {
        ModalBottomSheet(
            onDismissRequest = { showLibrarySheet = false },
            containerColor = ObsidianColors.SurfaceContainer,
            contentColor = ObsidianColors.OnSurface,
            scrimColor = ObsidianColors.Scrim.copy(alpha = 0.65f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { ObsidianSheetDragHandle() }
        ) {
            LibrarySheetContent(
                selectedTab = libraryTab,
                onSelectTab = { libraryTab = it },
                bookmarks = bookmarks,
                history = history,
                onNavigate = { url ->
                    showLibrarySheet = false
                    navigateTo(url)
                },
                onRemoveBookmark = { url -> bookmarks = storage.removeBookmark(url) },
                onRemoveHistory = { url -> history = storage.removeHistory(url) },
                onClearHistory = { history = storage.clearHistory() }
            )
        }
    }

    // Bottom sheet: Detected videos list
    if (showMediaListSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMediaListSheet = false },
            containerColor = ObsidianColors.SurfaceContainer,
            contentColor = ObsidianColors.OnSurface,
            scrimColor = ObsidianColors.Scrim.copy(alpha = 0.65f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { ObsidianSheetDragHandle() }
        ) {
            DetectedVideosSheetContent(
                detectedList = detectedList,
                onClear = {
                    detectedList.clear()
                    showMediaListSheet = false
                },
                onSelectMedia = { media ->
                    showMediaListSheet = false
                    selectedMediaForClip = media
                }
            )
        }
    }

    // Bottom sheet: Clip trimmer
    selectedMediaForClip?.let { media ->
        ModalBottomSheet(
            onDismissRequest = { selectedMediaForClip = null },
            containerColor = ObsidianColors.SurfaceContainer,
            contentColor = ObsidianColors.OnSurface,
            scrimColor = ObsidianColors.Scrim.copy(alpha = 0.7f),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { ObsidianSheetDragHandle() }
        ) {
            ClipTrimmerSheet(
                media = media,
                onDismiss = { selectedMediaForClip = null }
            )
        }
    }
}

@Composable
private fun ObsidianSheetDragHandle() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(ObsidianColors.Primary.copy(alpha = 0.08f))
        )
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(ObsidianColors.OutlineVariant)
        )
        Spacer(Modifier.height(12.dp))
    }
}
