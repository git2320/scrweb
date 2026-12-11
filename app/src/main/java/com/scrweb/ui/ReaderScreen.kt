package com.scrweb.ui

import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewAssetLoader
import com.scrweb.crawl.UrlTools
import com.scrweb.data.IndexStore
import com.scrweb.data.ReaderThemeValue
import com.scrweb.data.SearchStore
import com.scrweb.data.Settings
import com.scrweb.data.SiteExporter
import com.scrweb.data.SiteInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    site: SiteInfo,
    initialFile: String? = null,
    onBack: () -> Unit,
    onDelete: (SiteInfo) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { IndexStore(context) }
    val appSettings = remember { Settings(context) }
    val siteDir = remember(site.id) { store.siteDir(site.id) }

    var pageTitle by remember(site.id) { mutableStateOf(site.displayTitle) }
    var progress by remember { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showAppearance by remember { mutableStateOf(false) }
    var readerScale by remember { mutableIntStateOf(appSettings.readerScale) }
    var readerTheme by remember { mutableStateOf(appSettings.readerTheme) }

    val resumeScroll = initialFile.isNullOrBlank()
    val startFile = remember(site.id, initialFile) {
        val candidates = listOfNotNull(
            initialFile,
            appSettings.lastPage(site.id),
            site.startPageFile,
            site.lastPageFile
        )
        candidates.firstOrNull { it.isNotBlank() && File(siteDir, it).isFile }
            ?: candidates.firstOrNull { it.isNotBlank() }
            ?: ""
    }
    val startUrl = remember(site.id, startFile) {
        if (startFile.isBlank()) "" else UrlTools.assetLocalUrl(site.id, startFile)
    }

    var currentFile by remember(site.id) { mutableStateOf(startFile) }
    val scrollPositions = remember(site.id) { mutableMapOf<String, Int>() }
    var restoredFor by remember(site.id) { mutableStateOf("") }

    val savePosition: (WebView?, String) -> Unit = { view, file ->
        if (view != null && file.isNotBlank()) {
            val y = view.scrollY.coerceAtLeast(0)
            scrollPositions[file] = y
            appSettings.saveReadingPosition(site.id, file, y)
        }
    }

    val webView = remember(site.id) {
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler(
                "/site/${site.id}/",
                LocalPathHandler(siteDir, site.id) { appSettings.readerTheme }
            )
            .build()
        WebView(context).apply {
            WebView.setWebContentsDebuggingEnabled(false)
            settings.javaScriptEnabled = false
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.loadsImagesAutomatically = true
            settings.blockNetworkImage = false
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            settings.defaultTextEncodingName = "utf-8"
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.mediaPlaybackRequiresUserGesture = true
            settings.textZoom = readerScale
            setBackgroundColor(android.graphics.Color.WHITE)
            setOnScrollChangeListener { view, _, scrollY, _, _ ->
                val file = url?.substringAfterLast('/')
                if (!file.isNullOrBlank()) scrollPositions[file] = scrollY.coerceAtLeast(0)
            }
            runCatching { WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false) }
            webViewClient = OfflineWebViewClient(
                loader = loader,
                onPageFinishedCallback = { url ->
                    val file = url.substringAfterLast('/')
                    if (file.isNotBlank() && !file.contains("appassets")) {
                        currentFile = file
                    }
                    if (restoredFor != url) {
                        restoredFor = url
                        val saved = scrollPositions[file]
                            ?: if (resumeScroll && file == startFile) appSettings.lastScroll(site.id) else 0
                        postDelayed({
                            scrollTo(0, saved)
                            savePosition(this, file)
                        }, 80)
                    } else {
                        savePosition(this, file)
                    }
                },
                onExternalUrl = { external -> openExternal(context, external) }
            )
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progress = newProgress
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank() && !title.contains("appassets")) {
                        pageTitle = title
                    }
                }
            }
            if (startUrl.isNotBlank()) loadUrl(startUrl)
        }
    }

    DisposableEffect(webView) {
        onDispose {
            val openFile = webView.url?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: currentFile
            runCatching { savePosition(webView, openFile) }
            webView.stopLoading()
            webView.destroy()
        }
    }

    fun applyTheme(theme: String) {
        savePosition(webView, currentFile)
        restoredFor = ""
        readerTheme = theme
        appSettings.readerTheme = theme
        webView.reload()
    }

    BackHandler {
        if (webView.canGoBack()) webView.goBack() else onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = pageTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { if (webView.canGoBack()) webView.goBack() else onBack() }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        onClick = { showAppearance = true },
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Text("Aa", style = MaterialTheme.typography.titleMedium)
                    }
                    IconButton(onClick = {
                        val file = currentFile
                        scope.launch {
                            val url = withContext(Dispatchers.IO) {
                                runCatching { SearchStore(siteDir).urlForFile(file) }.getOrNull()
                            } ?: site.startUrl
                            shareLink(context, url, pageTitle)
                        }
                    }) {
                        Icon(Icons.Default.Share, contentDescription = "Share article link")
                    }
                    IconButton(onClick = { webView.reload() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reload")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Open original online") },
                                onClick = {
                                    menuOpen = false
                                    val file = currentFile
                                    scope.launch {
                                        val url = withContext(Dispatchers.IO) {
                                            runCatching {
                                                SearchStore(siteDir).urlForFile(file)
                                            }.getOrNull()
                                        } ?: site.startUrl
                                        openExternal(context, url)
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Export offline copy as ZIP") },
                                onClick = {
                                    menuOpen = false
                                    scope.launch {
                                        val file = withContext(Dispatchers.IO) {
                                            SiteExporter.export(context, site, siteDir)
                                        }
                                        if (file != null) {
                                            shareZip(context, file, site.displayTitle)
                                        }
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete offline copy") },
                                onClick = {
                                    menuOpen = false
                                    confirmDelete = true
                                }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(3.dp)
                )
            }
            Box(modifier = Modifier.fillMaxSize()) {
                if (startUrl.isBlank()) {
                    Text(
                        text = "This saved copy has no pages.",
                        modifier = Modifier.align(Alignment.Center).padding(24.dp)
                    )
                } else {
                    AndroidView(
                        factory = { webView },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }

    if (showAppearance) {
        AlertDialog(
            onDismissRequest = { showAppearance = false },
            title = { Text("Reading") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Text size", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "${readerScale}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Slider(
                        value = readerScale.toFloat(),
                        onValueChange = { value ->
                            val rounded = (value / 5f).toInt() * 5
                            readerScale = rounded
                            appSettings.readerScale = rounded
                            webView.settings.textZoom = rounded
                        },
                        valueRange = 80f..200f,
                        steps = 23
                    )
                    Text("Page theme", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            ReaderThemeValue.ORIGINAL to "Original",
                            ReaderThemeValue.LIGHT to "Light",
                            ReaderThemeValue.SEPIA to "Sepia",
                            ReaderThemeValue.DARK to "Dark"
                        ).forEach { (value, label) ->
                            FilterChip(
                                selected = readerTheme == value,
                                onClick = { applyTheme(value) },
                                label = { Text(label) }
                            )
                        }
                    }
                    HorizontalDivider()
                    Text(
                        "Text size applies immediately. Changing the theme reloads " +
                            "the page and keeps your place.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAppearance = false }) { Text("Done") }
            }
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete offline copy?") },
            text = { Text("“${site.displayTitle}” and all its saved files will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete(site)
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            }
        )
    }
}
