package com.scrweb

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.scrweb.crawl.CrawlManager
import com.scrweb.crawl.CrawlService
import com.scrweb.data.IndexStore
import com.scrweb.data.Settings
import com.scrweb.ui.HomeScreen
import com.scrweb.ui.ReaderScreen
import com.scrweb.ui.ScrwebTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ScrwebTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    ScrwebApp()
                }
            }
        }
    }
}

@Composable
private fun ScrwebApp() {
    val context = LocalContext.current
    val store = remember { IndexStore(context) }
    val settings = remember { Settings(context) }

    var sites by remember { mutableStateOf(store.list()) }
    var openedSiteId by rememberSaveable { mutableStateOf<String?>(null) }
    var openedFile by rememberSaveable { mutableStateOf<String?>(null) }
    val crawl by CrawlManager.state.collectAsState()
    val snackbarHost = remember { SnackbarHostState() }

    LaunchedEffect(crawl.finishedTick) {
        if (crawl.finishedTick > 0) {
            sites = store.list()
            val saved = crawl.siteId?.let { store.get(it) }
            if (saved != null) {
                snackbarHost.showSnackbar("Saved ${saved.pageCount} pages of ${saved.displayTitle}")
            }
        }
    }

    LaunchedEffect(crawl.error) {
        val error = crawl.error
        if (error != null) {
            sites = store.list()
            snackbarHost.showSnackbar(error)
            CrawlManager.clearError()
        }
    }

    val openedSite = sites.firstOrNull { it.id == openedSiteId }

    if (openedSite != null) {
        ReaderScreen(
            site = openedSite,
            initialFile = openedFile,
            onBack = {
                openedSiteId = null
                openedFile = null
            },
            onDelete = { site ->
                store.delete(site.id)
                sites = store.list()
                openedSiteId = null
                openedFile = null
            }
        )
    } else {
        HomeScreen(
            sites = sites,
            crawl = crawl,
            settings = settings,
            snackbarHost = snackbarHost,
            onOpen = {
                openedFile = null
                openedSiteId = it.id
            },
            onOpenPage = { site, file ->
                openedFile = file
                openedSiteId = site.id
            },
            onDelete = { site ->
                store.delete(site.id)
                sites = store.list()
            },
            onRename = { site, name ->
                store.rename(site.id, name)
                sites = store.list()
            },
            onResume = { site -> CrawlService.resume(context, site.id) },
            onStart = { url, options -> CrawlService.start(context, url, options) },
            onCancel = { CrawlService.cancel(context) },
            onDismissError = { CrawlManager.clearError() }
        )
    }
}
