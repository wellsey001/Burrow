package com.wellsey.burrow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.wellsey.burrow.data.FileEntry
import com.wellsey.burrow.data.ListKind
import com.wellsey.burrow.ui.FilesViewModel
import com.wellsey.burrow.ui.NetworkViewModel
import com.wellsey.burrow.ui.components.ProgressBanner
import com.wellsey.burrow.ui.screens.BrowserScreen
import com.wellsey.burrow.ui.screens.CleanupScreen
import com.wellsey.burrow.ui.screens.HomeScreen
import com.wellsey.burrow.ui.screens.ListScreen
import com.wellsey.burrow.ui.screens.NetworkScreen
import com.wellsey.burrow.ui.screens.PermissionScreen
import com.wellsey.burrow.ui.screens.SearchScreen
import com.wellsey.burrow.ui.screens.hasAllFilesAccess
import com.wellsey.burrow.ui.theme.BurrowTheme
import com.wellsey.burrow.util.openFile
import com.wellsey.burrow.util.openWith
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: FilesViewModel by viewModels()
    private val net: NetworkViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Opening.play(this, savedInstanceState, R.raw.opening, 0xFF1F3A2E.toInt())
        // Transfers show their progress as a notification while Burrow is in the background
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            savedInstanceState == null
        ) {
            val prefs = getSharedPreferences("burrow", MODE_PRIVATE)
            if (!prefs.getBoolean("askedNotifications", false)) {
                prefs.edit().putBoolean("askedNotifications", true).apply()
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
            }
        }
        if (savedInstanceState == null) take(intent)
        setContent {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
            BurrowTheme {
com.wellsey.burrow.SeasonalTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    BurrowRoot(vm, net)
                }
            }
}
        
            com.wellsey.burrow.SeasonalLayer()
        }
    }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    /** A file found by Knock-Off's search. Any app can open this screen, so only take paths Burrow handed out itself. */
    private fun take(intent: android.content.Intent?) {
        if (Suite.signed(this, intent)) intent?.getStringExtra(EXTRA_FILE)?.let { fileRequest.value = it }
    }

    companion object {
        const val EXTRA_FILE = "com.wellsey.burrow.FILE"
        val fileRequest = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    }
}

private enum class Tab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector) {
    Home("Home", Icons.Outlined.Home, Icons.Filled.Home),
    Browse("Browse", Icons.Outlined.Folder, Icons.Filled.Folder),
    Cleanup("Clean up", Icons.Outlined.CleaningServices, Icons.Filled.CleaningServices),
}

@Composable
private fun BurrowRoot(vm: FilesViewModel, net: NetworkViewModel) {
    var granted by remember { mutableStateOf(hasAllFilesAccess()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        granted = hasAllFilesAccess()
        if (granted) {
            vm.refreshVolumes()
            vm.reload()
        }
    }
    LaunchedEffect(granted) { if (granted) vm.start() }

    if (!granted) {
        PermissionScreen()
        return
    }

    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val localProgress by vm.progress.collectAsStateWithLifecycle()
    val netProgress by net.progress.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var zipChoice by remember { mutableStateOf<FileEntry?>(null) }
    val nav = rememberNavController()

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { net.messages.collect { snackbar.showSnackbar(it) } }

    val openEntry: (FileEntry) -> Unit = { e ->
        when {
            e.isDir -> {
                vm.open(e.file); tab = Tab.Browse
                nav.popBackStack("main", inclusive = false)
            }
            e.extension == "zip" -> zipChoice = e
            !openFile(context, e.file) -> openWith(context, e.file)
        }
    }
    val asked by MainActivity.fileRequest.collectAsStateWithLifecycle()
    LaunchedEffect(asked) {
        val f = File(asked ?: return@LaunchedEffect)
        MainActivity.fileRequest.value = null
        if (f.exists()) openEntry(FileEntry.from(f))
    }
    val showInFolder: (FileEntry) -> Unit = { e ->
        vm.open(if (e.isDir) e.file else e.file.parentFile ?: e.file)
        tab = Tab.Browse
        nav.popBackStack("main", inclusive = false)
    }
    val openDir: (File) -> Unit = { d ->
        vm.open(d); tab = Tab.Browse
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            Column {
                localProgress?.let { ProgressBanner(it, onCancel = { vm.cancelOp() }) }
                    ?: netProgress?.let { ProgressBanner(it, onCancel = { net.cancelOp() }) }
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = {
                                tab = t
                                nav.popBackStack("main", inclusive = false)
                            },
                            icon = { Icon(if (tab == t) t.selectedIcon else t.icon, null) },
                            label = { Text(t.label, fontWeight = if (tab == t) FontWeight.Bold else FontWeight.SemiBold) },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.primary,
                                selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            NavHost(
                navController = nav,
                startDestination = "main",
                enterTransition = { fadeIn(tween(150)) },
                exitTransition = { fadeOut(tween(150)) },
            ) {
                composable("main") {
                    when (tab) {
                        Tab.Home -> HomeScreen(
                            vm = vm,
                            onOpenDir = openDir,
                            onOpenList = { nav.navigate("list/${it.name}") },
                            onOpenFile = openEntry,
                            onSearch = { nav.navigate("search") },
                            net = net,
                            onOpenServer = { server ->
                                net.openServer(server)
                                nav.navigate("network")
                            },
                            onOpenPin = { pin ->
                                val server = net.servers.value.firstOrNull { it.id == pin.serverId }
                                if (server != null) {
                                    net.go(com.wellsey.burrow.ui.NetLocation(server, pin.share, pin.path))
                                    nav.navigate("network")
                                }
                            },
                            onSettings = { nav.navigate("settings") },
                        )
                        Tab.Browse -> BrowserScreen(
                            vm = vm,
                            onOpenFile = openEntry,
                            onSearch = { nav.navigate("search") },
                            onLeave = { tab = Tab.Home },
                        )
                        Tab.Cleanup -> CleanupScreen(vm, onOpenList = { nav.navigate("list/${it.name}") })
                    }
                }
                composable("list/{kind}") { entry ->
                    val kind = runCatching { ListKind.valueOf(entry.arguments?.getString("kind") ?: "") }
                        .getOrDefault(ListKind.Recent)
                    ListScreen(
                        vm = vm,
                        kind = kind,
                        onBack = { nav.popBackStack() },
                        onOpenFile = openEntry,
                        onShowInFolder = showInFolder,
                    )
                }
                composable("network") {
                    NetworkScreen(
                        vm = vm,
                        net = net,
                        onBack = { nav.popBackStack() },
                        onOpenLocalFile = { f -> if (!openFile(context, f)) openWith(context, f) },
                        onStream = { uri, mime, title ->
                            // Burrow's own player reads straight from the server
                            context.startActivity(com.wellsey.burrow.ui.player.PlayerActivity.intent(context, uri, mime, title))
                        },
                    )
                }
                composable("settings") {
                    com.wellsey.burrow.ui.screens.SettingsScreen(onBack = { nav.popBackStack() })
                }
                composable("search") {
                    SearchScreen(
                        vm = vm,
                        onBack = { nav.popBackStack() },
                        onOpenFile = openEntry,
                        onOpenFolder = showInFolder,
                    )
                }
            }
        }
    }

    zipChoice?.let { e ->
        AlertDialog(
            onDismissRequest = { zipChoice = null },
            title = { Text(e.name) },
            text = { Text("Extract this zip into a new folder next to it, or open it in another app?") },
            confirmButton = {
                TextButton(onClick = { zipChoice = null; vm.unzip(e); tab = Tab.Browse }) { Text("Extract") }
            },
            dismissButton = {
                TextButton(onClick = { zipChoice = null; openWith(context, e.file) }) { Text("Open with…") }
            },
        )
    }
}
