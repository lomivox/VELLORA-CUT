package com.vellora.cut.autogen.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vellora.cut.BuildConfig
import com.vellora.cut.autogen.data.SecureCredentialStore
import com.vellora.cut.autogen.network.ChannelAuth
import com.vellora.cut.autogen.network.YouTubeAccounts
import com.vellora.cut.autogen.network.YouTubeAvatarCache
import com.vellora.cut.autogen.network.YtVideo
import com.vellora.cut.update.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Every screen of the YTIQ app. The bottom bar shows the first five; the menu (hamburger) reaches all of them. */
enum class YtiqScreen(val label: String, val icon: String) {
    Home("Home", "🏠"),
    Optimize("Optimize", "📈"),
    Research("Research", "🔍"),
    Videos("My Videos", "🎬"),
    Captions("Captions", "📝"),
    Studio("Studio numbers", "📊"),
    Growth("Growth", "📈"),
    Thumbnails("Thumbnails", "🖼️"),
    Coach("AI Coach", "💬"),
    Daily("Daily Ideas", "💡"),
    Competitors("Competitors", "👁️"),
    Subscribers("Subscribers", "👥"),
    Learn("Learn", "🎓"),
    Create("Upload", "⬆️"),
    Generate("Generate", "🪄"),
    Memory("Memory", "🧠"),
    Settings("Settings", "⚙️")
}

private val YtiqBottomTabs = listOf(
    YtiqScreen.Home, YtiqScreen.Optimize, YtiqScreen.Research, YtiqScreen.Thumbnails, YtiqScreen.Create
)

/**
 * Start screen of the YTIQ app: bottom bar (Home, Optimize, Research, Thumbnails, Upload) plus a side menu
 * with the other tools. Everything shows the real channel (YouTube login) and real AI (Cloudflare accounts from Settings).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YtiqHomeScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dash = remember { YtiqDashboard() }
    val coach = remember { YtiqCoachState() }
    val thumbs = remember { mutableStateListOf<Bitmap>() }
    var screen by remember { mutableStateOf(YtiqScreen.Home) }
    var accounts by remember { mutableStateOf(YouTubeAccounts.list(context)) }
    var email by remember { mutableStateOf(YouTubeAccounts.selectedEmail(context)) }
    var showSheet by remember { mutableStateOf(false) }
    var sheetDialog by remember { mutableStateOf<String?>(null) } // "language", "plans", "help" or "logout"
    var channelMenuOpen by remember { mutableStateOf(false) }
    var toolsOpen by remember { mutableStateOf(true) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    // Accounts can change in Settings / Create; pick that up whenever the screen changes.
    LaunchedEffect(screen) {
        YouTubeAccounts.migrateLegacy(context)
        accounts = YouTubeAccounts.list(context)
        email = YouTubeAccounts.selectedEmail(context)
    }
    LaunchedEffect(email) { dash.load(context, email) }

    // Every channel's logo for the channel list: the selected channel's logo is saved when it loads; the others are
    // fetched once through the public YouTube API (needs the YouTube API key from Settings).
    var avatarTick by remember { mutableStateOf(0) }
    LaunchedEffect(accounts) {
        val apiKey = withContext(Dispatchers.IO) {
            try { SecureCredentialStore(context.applicationContext).youtubeApiKey } catch (e: Exception) { "" }
        }
        val added = withContext(Dispatchers.IO) { YouTubeAvatarCache.fetchMissing(context, accounts.map { it.email }, apiKey) }
        if (added) avatarTick++
    }
    LaunchedEffect(dash.channel) {
        val url = dash.channel?.avatarUrl
        val key = email
        if (url != null && key != null) {
            YouTubeAvatarCache.put(context, key, url)
            avatarTick++
        }
    }

    // Tapping the "new version" notification opens Settings, where the Update card is.
    LaunchedEffect(AppUpdater.openRequest) {
        if (AppUpdater.openRequest) {
            screen = YtiqScreen.Settings
            AppUpdater.openRequest = false
        }
    }

    // Back: close the side menu first, then go back to Home, and on Home close the app (2nd press).
    LaunchedEffect(Unit) {
        com.vellora.cut.autogen.memory.ChannelMemory.init(context)
        com.vellora.cut.autogen.work.OutcomeWorker.schedule(context)
    }
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }
    BackHandler(enabled = screen != YtiqScreen.Home && !drawerState.isOpen) { screen = YtiqScreen.Home }
    ExitOnDoubleBack(enabled = screen == YtiqScreen.Home && !drawerState.isOpen)

    val update = AppUpdater.info
    val updateName = update?.takeIf { it.code != AppUpdater.ignoredCode }?.name

    fun refresh() {
        scope.launch { dash.load(context, email) }
    }

    // The top bar shows the channel's own name + logo; the Gmail is shown only at the bottom of the side menu.
    val channelName: String? = dash.channel?.title?.takeIf { it.isNotBlank() }
        ?: accounts.firstOrNull { it.email.equals(email, ignoreCase = true) }?.label
    val connectedGmail: String? = accounts.firstOrNull { it.email.equals(email, ignoreCase = true) }?.gmail

    // Tapping a video plays it inside the app; the browser is only the fallback button in the player.
    var playingVideo by remember { mutableStateOf<YtVideo?>(null) }
    fun openVideo(v: YtVideo) { playingVideo = v }

    fun openInBrowser(v: YtVideo) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=${v.id}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            // no app can open the link
        }
    }

    fun go(s: YtiqScreen) {
        screen = s
        scope.launch { drawerState.close() }
    }

    fun send(q: String) {
        scope.launch { coach.send(context, dash, q) }
    }

    /** Opens the Coach and sends [q] to it. */
    fun ask(q: String) {
        screen = YtiqScreen.Coach
        send(q)
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = YtBg) {
                Column(modifier = Modifier.fillMaxHeight().padding(horizontal = 12.dp)) {
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Spacer(modifier = Modifier.height(12.dp))
                        YtiqDrawerItem("🏠", "Home", screen == YtiqScreen.Home) { go(YtiqScreen.Home) }
                        YtiqDrawerItem("📈", "Optimize", screen == YtiqScreen.Optimize) { go(YtiqScreen.Optimize) }
                        YtiqDrawerItem("📈", "Growth", screen == YtiqScreen.Growth) { go(YtiqScreen.Growth) }
                        YtiqDrawerItem("💬", "AI Coach", screen == YtiqScreen.Coach) { go(YtiqScreen.Coach) }
                        YtiqDrawerItem("🧠", "Memory", screen == YtiqScreen.Memory) { go(YtiqScreen.Memory) }
                        YtiqDrawerItem("✏️", "New Chat", false) {
                            coach.reset()
                            go(YtiqScreen.Coach)
                        }
                        YtiqDrawerItem("🔍", "Research", screen == YtiqScreen.Research) { go(YtiqScreen.Research) }
                        YtiqDrawerItem("🎬", "My Videos", screen == YtiqScreen.Videos) { go(YtiqScreen.Videos) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .clickable { toolsOpen = !toolsOpen }
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "More tools", color = YtMuted, fontSize = 16.sp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = if (toolsOpen) "⌃" else "⌄", color = YtMuted, fontSize = 16.sp)
                        }
                        if (toolsOpen) {
                            listOf(
                                YtiqScreen.Studio, YtiqScreen.Captions, YtiqScreen.Daily, YtiqScreen.Competitors, YtiqScreen.Subscribers, YtiqScreen.Learn,
                                YtiqScreen.Create, YtiqScreen.Thumbnails, YtiqScreen.Generate
                            ).forEach { s ->
                                YtiqDrawerItem(s.icon, s.label, screen == s) { go(s) }
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                    // Account row: tap for account settings / update
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(YtCard)
                            .clickable { showSheet = true }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "✉️", fontSize = 18.sp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            // The Gmail YTIQ is connected with — shown only here, nowhere else in the app.
                            Text(
                                text = connectedGmail ?: "Connect YouTube",
                                color = YtText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    ) {
        Column(modifier = Modifier.fillMaxSize().background(YtBg)) {
            // Top bar: hamburger + screen name
            Row(
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(YtCard)
                        .clickable { scope.launch { drawerState.open() } },
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "☰", color = YtText, fontSize = 20.sp)
                    if (updateName != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFFF6B6B))
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                // Channel logo + name; tap it to switch between the connected channels.
                Box(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(24.dp))
                            .clickable(enabled = accounts.isNotEmpty()) { channelMenuOpen = true }
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (channelName != null) {
                            RemoteImage(
                                url = dash.channel?.avatarUrl,
                                modifier = Modifier.size(32.dp).clip(CircleShape)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                        }
                        Text(
                            text = channelName ?: screen.label,
                            color = YtText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (channelName != null && accounts.isNotEmpty()) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = "▾", color = YtMuted, fontSize = 14.sp)
                        }
                    }
                    DropdownMenu(
                        expanded = channelMenuOpen,
                        onDismissRequest = { channelMenuOpen = false },
                        modifier = Modifier.background(YtCard)
                    ) {
                        accounts.forEach { acc ->
                            val isSelected = acc.email.equals(email, ignoreCase = true)
                            val logo = if (avatarTick >= 0) YouTubeAvatarCache.get(context, acc.email) else null
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = acc.label, color = YtText, fontSize = 15.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                },
                                leadingIcon = {
                                    if (logo != null) {
                                        RemoteImage(url = logo, modifier = Modifier.size(28.dp).clip(CircleShape))
                                    } else {
                                        Text(text = "📺", color = YtText, fontSize = 15.sp)
                                    }
                                },
                                trailingIcon = { if (isSelected) Text(text = "✓", color = YtText, fontSize = 15.sp) },
                                onClick = {
                                    channelMenuOpen = false
                                    YouTubeAccounts.select(context, acc.email)
                                    email = acc.email
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(text = "+ Add channel", color = YtText, fontSize = 15.sp) },
                            onClick = { channelMenuOpen = false; go(YtiqScreen.Settings) }
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .consumeWindowInsets(WindowInsets.navigationBars)
                    .consumeWindowInsets(WindowInsets.statusBars)
            ) {
                when (screen) {
                    YtiqScreen.Home -> YtiqHomeTab(
                        dash = dash,
                        accounts = accounts,
                        selectedEmail = email,
                        onSelectAccount = { YouTubeAccounts.select(context, it); email = it },
                        onOpenSettings = { screen = YtiqScreen.Settings },
                        onRefresh = { refresh() },
                        onOpenVideo = { openVideo(it) },
                        updateVersion = updateName
                    )
                    YtiqScreen.Optimize -> YtiqOptimizeScreen(
                        dash = dash,
                        onAsk = { ask(it) },
                        onOpenCreate = { screen = YtiqScreen.Create },
                        onOpenVideo = { openVideo(it) }
                    )
                    YtiqScreen.Videos -> YtiqVideoManagerScreen(
                        email = email,
                        uploadsId = dash.channel?.uploadsPlaylistId
                            ?: email?.substringAfter(ChannelAuth.KEY_SEPARATOR, "")?.takeIf { it.startsWith("UC") }?.let { "UU" + it.drop(2) },
                        onPlay = { id, title -> playingVideo = YtVideo(id, title, null, "", 0L, 0L, 0L) }
                    )
                    YtiqScreen.Captions -> YtiqCaptionsScreen()
                    YtiqScreen.Studio -> YtiqStudioScreen()
                    YtiqScreen.Research -> YtiqResearchScreen(
                        competitorsMode = true,
                        onAsk = { ask(it) },
                        onPlay = { id, title -> playingVideo = YtVideo(id, title, null, "", 0L, 0L, 0L) },
                        ownTitles = dash.videos.map { it.title },
                        ownChannelTitle = dash.channel?.title,
                        ownSubscribers = dash.channel?.takeIf { !it.subsHidden }?.subscribers,
                        ownAccountKey = email
                    )
                    YtiqScreen.Competitors -> YtiqResearchScreen(
                        competitorsMode = true,
                        onAsk = { ask(it) },
                        onPlay = { id, title -> playingVideo = YtVideo(id, title, null, "", 0L, 0L, 0L) },
                        ownTitles = dash.videos.map { it.title },
                        ownChannelTitle = dash.channel?.title,
                        ownSubscribers = dash.channel?.takeIf { !it.subsHidden }?.subscribers,
                        ownAccountKey = email
                    )
                    YtiqScreen.Thumbnails -> YtiqThumbnailScreen(thumbs)
                    YtiqScreen.Coach -> YtiqCoachScreen(coach = coach, onSend = { send(it) })
                    YtiqScreen.Subscribers -> YtiqSubscribersScreen(dash = dash, onAsk = { ask(it) })
                    YtiqScreen.Daily -> YtiqAiToolScreen(
                        dash, "Fresh ideas every day from your channel's real data.", YtiqDailyActions
                    )
                    YtiqScreen.Learn -> YtiqAiToolScreen(
                        dash, "Learn: every answer is based on your own channel.", YtiqLearnActions
                    )
                    YtiqScreen.Generate -> YtiqAiToolScreen(
                        dash, "Ideas, script, tags and description in one tap.", YtiqGenerateActions
                    )
                    YtiqScreen.Create -> Box(modifier = Modifier.fillMaxSize()) {
                        ShortsMetadataScreen(onBack = { screen = YtiqScreen.Home })
                    }
                    YtiqScreen.Growth -> YtiqGrowthScreen()
                    YtiqScreen.Memory -> YtiqMemoryScreen()
                    YtiqScreen.Settings -> Box(modifier = Modifier.fillMaxSize()) {
                        SettingsScreen(onBack = { screen = YtiqScreen.Home })
                    }
                }
            }
            YtiqNavBar(selected = screen, onSelect = { go(it) })
        }
    }

    playingVideo?.let { v ->
        InAppVideoPlayer(
            videoId = v.id,
            title = v.title,
            onOpenOnYouTube = { openInBrowser(v) },
            onClose = { playingVideo = null }
        )
    }

    if (showSheet) {
        ModalBottomSheet(onDismissRequest = { showSheet = false }, containerColor = YtCard) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)
            ) {
                YtiqDrawerItem("⚙️", "Account Settings", false) { showSheet = false; go(YtiqScreen.Settings) }
                YtiqDrawerItem("🌐", "Language", false) { sheetDialog = "language" }
                YtiqDrawerItem("💳", "Plans", false) { sheetDialog = "plans" }
                YtiqDrawerItem("❓", "Help", false) { sheetDialog = "help" }
                YtiqDrawerItem("🔄", "Check for Updates", false) { showSheet = false; go(YtiqScreen.Settings) }
                YtiqDrawerItem("🔒", "Privacy policy", false) { openPage(context, "https://ytiq.pages.dev/privacy") }
                YtiqDrawerItem("📄", "Terms of service", false) { openPage(context, "https://ytiq.pages.dev/terms") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        YtiqDrawerItem("↪️", "Logout", false) { sheetDialog = "logout" }
                    }
                    Text(text = BuildConfig.VERSION_NAME, color = YtMuted, fontSize = 13.sp, modifier = Modifier.padding(end = 14.dp))
                }
            }
        }
    }

    sheetDialog?.let { which ->
        val close = { sheetDialog = null }
        when (which) {
            "language" -> AlertDialog(
                onDismissRequest = close,
                containerColor = YtCard,
                title = { Text(text = "Language", color = YtText) },
                text = {
                    Column {
                        Text(text = "Used for titles, descriptions, tags and Coach answers.", color = YtMuted, fontSize = 12.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                        listOf("English", "Urdu", "Roman Urdu").forEach { l ->
                            YtiqDrawerItem(if (YtiqPrefs.language(context) == l) "✓" else "○", l, false) {
                                YtiqPrefs.setLanguage(context, l)
                                close()
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = close) { Text(text = "Close", color = YtText) } }
            )
            "plans" -> AlertDialog(
                onDismissRequest = close,
                containerColor = YtCard,
                title = { Text(text = "Plans", color = YtText) },
                text = {
                    Text(
                        text = "YTIQ is free — no subscription.\n\nLimits come from YouTube's daily quota (shared by all searches and uploads) and from your AI quota.",
                        color = YtMuted, fontSize = 14.sp
                    )
                },
                confirmButton = { TextButton(onClick = close) { Text(text = "OK", color = YtText) } }
            )
            "help" -> AlertDialog(
                onDismissRequest = close,
                containerColor = YtCard,
                title = { Text(text = "Help", color = YtText) },
                text = {
                    Text(
                        text = "• Connect a channel: Account Settings → Choose and connect a channel.\n" +
                            "• Quota error: YouTube's daily quota resets about 12–1 PM Pakistan time.\n" +
                            "• Uploads keep running if you close the app.\n" +
                            "• AI not answering: check the Gemini key in Account Settings; the backup starts automatically.",
                        color = YtMuted, fontSize = 14.sp
                    )
                },
                confirmButton = { TextButton(onClick = close) { Text(text = "OK", color = YtText) } }
            )
            "logout" -> AlertDialog(
                onDismissRequest = close,
                containerColor = YtCard,
                title = { Text(text = "Log out of ${channelName ?: "this channel"}?", color = YtText) },
                text = { Text(text = "The channel is disconnected from this app. You can connect it again any time.", color = YtMuted, fontSize = 14.sp) },
                confirmButton = {
                    TextButton(onClick = {
                        val current = email
                        if (current != null) {
                            YouTubeAccounts.remove(context, current)
                            accounts = YouTubeAccounts.list(context)
                            email = YouTubeAccounts.selectedEmail(context)
                        }
                        sheetDialog = null
                        showSheet = false
                        screen = YtiqScreen.Home
                    }) { Text(text = "Log out", color = Color(0xFFFF6B6B)) }
                },
                dismissButton = { TextButton(onClick = close) { Text(text = "Cancel", color = YtText) } }
            )
            else -> close()
        }
    }
}

@Composable
private fun YtiqDrawerItem(icon: String, label: String, active: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (active) YtTrack else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = icon, fontSize = 20.sp)
        Spacer(modifier = Modifier.width(16.dp))
        Text(text = label, color = YtText, fontSize = 17.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun YtiqNavBar(selected: YtiqScreen, onSelect: (YtiqScreen) -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().background(YtBg).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Surface(shape = RoundedCornerShape(30.dp), color = YtCard, modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                YtiqBottomTabs.forEach { tab ->
                    val active = tab == selected
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(26.dp))
                            .background(if (active) YtTrack else Color.Transparent)
                            .clickable { onSelect(tab) }
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(text = tab.icon, fontSize = 20.sp)
                        Text(
                            text = if (tab == YtiqScreen.Coach) "Coach" else tab.label,
                            fontSize = 11.sp,
                            color = if (active) YtText else YtMuted,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** Opens a web page in the browser. */
private fun openPage(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        // no browser installed — nothing to do
    }
}
