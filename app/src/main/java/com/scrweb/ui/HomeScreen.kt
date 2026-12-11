package com.scrweb.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.LaunchedEffect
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
import com.scrweb.data.IndexStore
import com.scrweb.data.SearchHit
import com.scrweb.data.Settings
import com.scrweb.data.SiteExporter
import com.scrweb.data.SiteInfo
import com.scrweb.data.SiteSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val SORT_RECENT = 0
private const val SORT_NAME = 1
private const val SORT_SIZE = 2

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    sites: List<SiteInfo>,
    crawl: CrawlManager.State,
    settings: Settings,
    snackbarHost: SnackbarHostState,
    onOpen: (SiteInfo) -> Unit,
    onOpenPage: (SiteInfo, String) -> Unit,
    onDelete: (SiteInfo) -> Unit,
    onRename: (SiteInfo, String) -> Unit,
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
    var crossHostAssets by rememberSaveable { mutableStateOf(settings.crossHostAssets) }
    var wifiOnly by rememberSaveable { mutableStateOf(settings.wifiOnly) }
    var deleteTarget by remember { mutableStateOf<SiteInfo?>(null) }
    var renameTarget by remember { mutableStateOf<SiteInfo?>(null) }
    var renameText by remember { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var sortMode by rememberSaveable { mutableIntStateOf(SORT_RECENT) }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* download continues either way */ }

    val trimmedQuery = query.trim()

    LaunchedEffect(trimmedQuery, sites) {
        if (trimmedQuery.isBlank()) {
            hits = emptyList()
            return@LaunchedEffect
        }
        hits = withContext(Dispatchers.IO) {
            val store = IndexStore(context)
            SiteSearch.search(store.list(), { id -> store.siteDir(id) }, trimmedQuery)
        }
    }

    fun onUnmeteredNetwork(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        // Look at every connection, not only the active one: with a VPN running the
        // active network reports TRANSPORT_VPN, but Wi-Fi is still underneath it.
        @Suppress("DEPRECATION")
        return manager.allNetworks.any { network ->
            val capabilities = manager.getNetworkCapabilities(network) ?: return@any false
            val unmetered = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            unmetered && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }

    fun mayDownload(): Boolean {
        if (settings.wifiOnly && !onUnmeteredNetwork()) {
            scope.launch {
                snackbarHost.showSnackbar(
                    "Wi-Fi only is on. Connect to Wi-Fi or switch it off in Settings."
                )
            }
            return false
        }
        return true
    }

    fun resumeSite(site: SiteInfo) {
        if (!mayDownload()) return
        onResume(site)
    }

    fun startDownload() {
        if (crawl.running) return
        val input = url.trim()
        if (input.isBlank()) {
            scope.launch { snackbarHost.showSnackbar("Enter a website address first") }
            return
        }
        if (!mayDownload()) return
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
            scope.launch { snackbarHost.showSnackbar("Resuming “${resumable.displayTitle}”") }
            resumeSite(resumable)
            return
        }

        onStart(
            fullUrl,
            CrawlOptions(
                depth = depth,
                maxPages = maxPages,
                useSitemap = sitemap,
                downloadVideos = downloadVideos,
                allowExternalAssets = crossHostAssets
            )
        )
    }

    fun exportSite(site: SiteInfo) {
        scope.launch {
            snackbarHost.showSnackbar("Packing “${site.displayTitle}”…")
            val archive = withContext(Dispatchers.IO) {
                SiteExporter.export(context, site, IndexStore(context).siteDir(site.id))
            }
            if (archive == null) {
                snackbarHost.showSnackbar("Could not create the ZIP archive.")
            } else {
                shareZip(context, archive, site.displayTitle)
            }
        }
    }

    val sortedSites = remember(sites, sortMode) {
        when (sortMode) {
            SORT_NAME -> sites.sortedBy { it.displayTitle.lowercase(Locale.US) }
            SORT_SIZE -> sites.sortedByDescending { it.bytes }
            else -> sites.sortedByDescending { it.updatedAt }
        }
    }
    val visibleSites = remember(sortedSites, trimmedQuery) {
        if (trimmedQuery.isBlank()) sortedSites
        else sortedSites.filter {
            it.displayTitle.contains(trimmedQuery, ignoreCase = true) ||
                it.host.contains(trimmedQuery, ignoreCase = true) ||
                it.startUrl.contains(trimmedQuery, ignoreCase = true)
        }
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
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Saved websites", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (sites.isEmpty()) "" else
                            "${sites.size} · ${formatBytes(sites.sumOf { it.bytes })}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (sites.isNotEmpty()) {
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Search saved articles") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Default.Clear, contentDescription = "Clear search")
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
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

            if (trimmedQuery.isNotBlank()) {
                if (hits.isNotEmpty()) {
                    item {
                        SectionHeader("Articles", hits.size.toString())
                    }
                    items(hits, key = { "hit-${it.siteId}-${it.file}" }) { hit ->
                        val site = sites.firstOrNull { it.id == hit.siteId }
                        SearchHitCard(
                            hit = hit,
                            onClick = { if (site != null) onOpenPage(site, hit.file) }
                        )
                    }
                }
                if (visibleSites.isNotEmpty()) {
                    item { SectionHeader("Websites", visibleSites.size.toString()) }
                    items(visibleSites, key = { "site-${it.id}" }) { site ->
                        SiteCard(
                            site = site,
                            onOpen = { onOpen(site) },
                            onDelete = { deleteTarget = site },
                            onResume = { resumeSite(site) },
                            onRename = {
                                renameTarget = site
                                renameText = site.customTitle
                            },
                            onExport = { exportSite(site) }
                        )
                    }
                }
                if (hits.isEmpty() && visibleSites.isEmpty()) {
                    item {
                        Card {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    "No matches for “$trimmedQuery”",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    "Search looks inside every saved article. Try a shorter word.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            } else {
                if (sites.isNotEmpty()) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = sortMode == SORT_RECENT,
                                onClick = { sortMode = SORT_RECENT },
                                label = { Text("Recent") }
                            )
                            FilterChip(
                                selected = sortMode == SORT_NAME,
                                onClick = { sortMode = SORT_NAME },
                                label = { Text("A–Z") }
                            )
                            FilterChip(
                                selected = sortMode == SORT_SIZE,
                                onClick = { sortMode = SORT_SIZE },
                                label = { Text("Largest") }
                            )
                        }
                    }
                    items(sortedSites, key = { it.id }) { site ->
                        SiteCard(
                            site = site,
                            onOpen = { onOpen(site) },
                            onDelete = { deleteTarget = site },
                            onResume = { resumeSite(site) },
                            onRename = {
                                renameTarget = site
                                renameText = site.customTitle
                            },
                            onExport = { exportSite(site) }
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("Settings") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SettingSwitch(
                        title = "Download videos & audio",
                        description = "Off: only pictures, GIFs and page resources are saved. " +
                            "On: videos and audio are downloaded too.",
                        checked = downloadVideos,
                        onChange = {
                            downloadVideos = it
                            settings.downloadVideos = it
                        }
                    )
                    HorizontalDivider()
                    SettingSwitch(
                        title = "Images from other websites",
                        description = "Many sites keep pictures, icons and fonts on a separate " +
                            "CDN. On: save them so pages look complete offline.",
                        checked = crossHostAssets,
                        onChange = {
                            crossHostAssets = it
                            settings.crossHostAssets = it
                        }
                    )
                    HorizontalDivider()
                    SettingSwitch(
                        title = "Download on Wi-Fi only",
                        description = "Blocks new downloads and resumes on mobile data.",
                        checked = wifiOnly,
                        onChange = {
                            wifiOnly = it
                            settings.wifiOnly = it
                        }
                    )
                    HorizontalDivider()
                    Text(
                        "Download options apply to new downloads. A paused download keeps " +
                            "the settings it started with.",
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
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "scrweb downloads a whole website into this app. Every saved page, " +
                            "image and stylesheet stays on your phone, so reading works in " +
                            "airplane mode."
                    )
                    Text("• Links to other pages on the same site are followed down to the chosen depth.")
                    Text("• Articles linked from an article are downloaded too, along with their pictures.")
                    Text("• Scripts, iframes, trackers and common ad containers are removed.")
                    Text("• Sitemap reading finds articles that are not linked from the home page.")
                    Text("• Pages, pictures and styles download in parallel; pause any time and tap Resume.")
                    Text("• Search looks inside every saved article, even offline.")
                    Text("• Tap Aa while reading to change text size and switch to light, sepia or dark.")
                    Text("• Pictures and GIFs are saved by default; videos and audio are off in Settings.")
                    Text("• Export any site as a ZIP from its ⋮ menu to back it up or share it.")
                    Text(
                        "Limits: pages that only work after logging in or tapping cannot be saved.",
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

    renameTarget?.let { site ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename website") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Name") },
                        placeholder = { Text(site.title) },
                        singleLine = true
                    )
                    Text(
                        "Leave it empty to go back to the original page title.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = site
                    val name = renameText.trim()
                    renameTarget = null
                    onRename(target, name)
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }

    deleteTarget?.let { site ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete offline copy?") },
            text = { Text("“${site.displayTitle}” and all its saved files will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    val target = site
                    deleteTarget = null
                    onDelete(target)
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SectionHeader(title: String, count: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(
            count,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SearchHitCard(hit: SearchHit, onClick: () -> Unit) {
    Card {
        Column(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                hit.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (hit.snippet.isNotBlank()) {
                Text(
                    hit.snippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                hit.siteTitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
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
    onResume: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }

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
                    site.displayTitle,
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
                    buildString {
                        append("${site.pageCount} pages · ${site.assetCount} files · ${formatBytes(site.bytes)}")
                        if (site.readingMinutes > 0) append(" · ~${site.readingMinutes} min read")
                    },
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
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Website options")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        onClick = {
                            menuOpen = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Export as ZIP / share") },
                        onClick = {
                            menuOpen = false
                            onExport()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete offline copy") },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}
