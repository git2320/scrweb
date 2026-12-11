package com.scrweb.ui

import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import com.scrweb.data.SiteInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    site: SiteInfo,
    onBack: () -> Unit,
    onDelete: (SiteInfo) -> Unit
) {
    val context = LocalContext.current
    val store = remember { IndexStore(context) }
    val siteDir = remember(site.id) { store.siteDir(site.id) }

    var pageTitle by remember(site.id) { mutableStateOf(site.title) }
    var progress by remember { mutableIntStateOf(0) }
    var hasHistory by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val startFile = remember(site.id, site.startPageFile, site.lastPageFile) {
        site.startPageFile.ifBlank { site.lastPageFile }
    }
    val startUrl = remember(site.id, startFile) {
        if (startFile.isBlank()) "" else UrlTools.assetLocalUrl(site.id, startFile)
    }

    val webView = remember(site.id) {
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/site/${site.id}/", LocalPathHandler(siteDir, site.id))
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
            setBackgroundColor(android.graphics.Color.WHITE)
            runCatching { WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false) }
            webViewClient = OfflineWebViewClient(
                loader = loader,
                onPageFinishedCallback = { hasHistory = canGoBack() },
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
            webView.stopLoading()
            webView.destroy()
        }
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
                                    openExternal(context, site.startUrl)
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

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete offline copy?") },
            text = { Text("“${site.title}” and all its saved files will be removed from this phone.") },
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
