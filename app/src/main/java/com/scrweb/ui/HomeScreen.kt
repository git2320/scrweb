package com.scrweb.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.scrweb.crawl.CrawlManager
import com.scrweb.crawl.CrawlOptions
import com.scrweb.crawl.UrlTools
import com.scrweb.data.Settings
import com.scrweb.data.SiteInfo
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    sites: List<SiteInfo>,
    crawl: CrawlManager.State,
    settings: Settings,
    snackbarHost: SnackbarHostState,
    onOpen: (SiteInfo) -> Unit,
    onDelete: (SiteInfo) -> Unit,
    onResume: (SiteInfo) -> Unit,
    onStart: (String, CrawlOptions) -> Unit,
    onCancel: () -> Unit,
    onDismissError: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var url by rememberSaveable { mutableStateOf("") }
    var depth by rememberSaveable { mutableIntStateOf(settings.depth) }
    var maxPages by rememberSaveable { mutableIntStateOf(settings.maxPages) }
    var sitemap by rememberSaveable { mutableStateOf(settings.sitemap) }
    var showOptions by rememberSaveable { mutableStateOf(false) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var downloadVideos by rememberSaveable { mutableStateOf(settings.downloadVideos) }
    var deleteTarget by remember { mutableStateOf<SiteInfo?>(null) }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* download continues either way */ }

    fun startDownload() {
        if (crawl.running) return
        val input = url.trim()
        if (input.isBlank()) {
            scope.launch { snackbarHost.showSnackbar("Enter a website address first") }
            return
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        settings.depth = depth
        settings.maxPages = maxPages
        settings.sitemap = sitemap
        val fullUrl = if (input.contains("://")) input else "https://$input"

        val normalizedInput = UrlTools.normalize(fullUrl)
        val resumable = normalizedInput?.let { target ->
            sites.firstOrNull { !it.complete && UrlTools.normalize(it.startUrl) == target }
        }
        if (resumable != null) {
            scope.launch { snackbarHost.showSnackbar("Resuming “${resumable.title}”") }
            onResume(resumable)
            return
        }

        onStart(
            fullUrl,
            CrawlOptions(
                depth = depth,
                maxPages = maxPages,
                useSitemap = sitemap,
                downloadVideos = downloadVideos
            )
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHost) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("scrweb")
                        Text(
                            text = "websites, saved offline",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                    IconButton(onClick = { showHelp = true }) {
                        Icon(Icons.Default.Info, contentDescription = "How it works")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Add a website", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Website URL") },
                            placeholder = { Text("example.com or https://…") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go
                            ),
                            keyboardActions = KeyboardActions(onGo = { startDownload() })
                        )

                        OutlinedButton(onClick = { showOptions = !showOptions }) {
                            Text(
                                if (showOptions) "Hide options"
                                else "Options · depth $depth · up to $maxPages pages"
                            )
                        }

                        if (showOptions) {
                            HorizontalDivider()
                            Text("Follow links", style = MaterialTheme.typography.labelLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(1, 2, 3, 4).forEach { value ->
                                    FilterChip(
                                        selected = depth == value,
                                        onClick = { depth = value },
                                        label = { Text("$value") },
                                        enabled = !crawl.running
                                    )
                                }
                            }
                            Text(
                                "Depth 2 saves the page plus every article it links to. Depth 3 also saves their links.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Text("Maximum pages", style = MaterialTheme.typography.labelLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(50, 100, 200, 500).forEach { value ->
                                    FilterChip(
                                        selected = maxPages == value,
                                        onClick = { maxPages = value },
                                        label = { Text("$value") },
                                        enabled = !crawl.running
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Read sitemap", style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        "Finds every article the site lists in sitemap.xml",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = sitemap,
                                    onCheckedChange = { sitemap = it },
                                    enabled = !crawl.running
                                )
                            }
                        }

                        Button(
                            onClick = { startDownload() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !crawl.running
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Download for offline")
                        }

                        Text(
                            "Pages, articles, images, styles and fonts are saved to this phone. " +
                                "Scripts, trackers and ads are stripped out. Videos are skipped " +
                                "unless you enable them in Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (crawl.running) {
                item { DownloadProgressCard(crawl = crawl, onCancel = onCancel) }
            }

            if (crawl.error != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    crawl.error,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                TextButton(onClick = onDismissError) { Text("Dismiss") }
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Saved websites", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${sites.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (sites.isEmpty()) {
                item {
                    Card {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Nothing saved yet", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Paste a website above and tap Download. You can then read it " +
                                    "with no internet, no ads and no pop-ups.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            items(sites, key = { it.id }) { site ->
                SiteCard(
                    site = site,
                    onOpen = { onOpen(site) },
                    onDelete = { deleteTarget = site },
                    onResume = { onResume(site) }
                )
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("Settings") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Download videos & audio",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "Off: only pictures, GIFs and page resources are saved. " +
                                    "On: videos and audio are downloaded too.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = downloadVideos,
                            onCheckedChange = {
                                downloadVideos = it
                                settings.downloadVideos = it
                            }
                        )
                    }
                    HorizontalDivider()
                    Text(
                        "Applies to new downloads. A paused download keeps the media " +
                            "setting it started with.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettings = false }) { Text("Done") }
            }
        )
    }

    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text("How scrweb works") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "scrweb downloads a whole website into this app. Every saved page, " +
                            "image and stylesheet stays on your phone, so reading works in " +
                            "airplane mode."
                    )
                    Text("• Links to other pages on the same site are followed down to the chosen depth.")
                    Text("• Articles linked from an article are downloaded too, along with their pictures.")
                    Text("• Scripts, iframes, trackers and common ad containers are removed.")
                    Text("• Sitemap reading finds articles that are not linked from the home page.")
                    Text("• Pages and pictures download in parallel; pause any time and tap Resume on the site card to continue later.")
                    Text("• Pictures and GIFs are always saved. Videos and audio are off by default — enable them in Settings.")
                    Text("• Pages that point to another website are opened in your browser instead.")
                    Text(
                        "Limits: videos and content that only appears after tapping or logging in " +
                            "cannot be saved.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showHelp = false }) { Text("Got it") }
            }
        )
    }

    deleteTarget?.let { site ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete offline copy?") },
            text = { Text("“${site.title}” and all its saved files will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    onDelete(site)
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun DownloadProgressCard(crawl: CrawlManager.State, onCancel: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    "Saving website offline…",
                    style = MaterialTheme.typography.titleSmall
                )
            }

            if (crawl.total > 0) {
                LinearProgressIndicator(
                    progress = {
                        (crawl.done.toFloat() / crawl.total.toFloat()).coerceIn(0f, 1f)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Text(
                "${crawl.done} of ${crawl.total.coerceAtLeast(crawl.done)} pages · " +
                    "${crawl.assets} files · ${formatBytes(crawl.bytes)}",
                style = MaterialTheme.typography.bodySmall
            )
            if (crawl.currentUrl.isNotBlank()) {
                Text(
                    crawl.currentUrl,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onCancel) { Text("Pause download") }
        }
    }
}

@Composable
private fun SiteCard(
    site: SiteInfo,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    onResume: () -> Unit
) {
    Card {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    site.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    site.host.ifBlank { site.startUrl },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${site.pageCount} pages · ${site.assetCount} files · ${formatBytes(site.bytes)}",
                    style = MaterialTheme.typography.labelSmall
                )
                if (site.complete) {
                    Text(
                        "Saved ${formatWhen(site.updatedAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        "Paused · ${site.pageCount} pages saved · tap Resume",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }
            if (!site.complete) {
                TextButton(onClick = onResume) { Text("Resume") }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete saved copy")
            }
        }
    }
}
