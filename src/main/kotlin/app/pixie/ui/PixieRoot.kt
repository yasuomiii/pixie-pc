package app.pixie.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.clipToBounds
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.savedstate.read
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.pixie.CrashReporter
import app.pixie.files.Folders
import app.pixie.PixieApp
import app.pixie.data.Defaults
import app.pixie.ui.components.LocalAnimScope
import app.pixie.ui.components.LocalSharedScope
import app.pixie.ui.components.PIcon
import app.pixie.ui.components.PixieTabBar
import app.pixie.ui.components.TabItem
import app.pixie.ui.components.sharedBounds
import app.pixie.ui.screens.ChatScreen
import app.pixie.ui.screens.ChatViewModel
import app.pixie.ui.screens.ConversationsScreen
import app.pixie.ui.screens.ConversationsViewModel
import app.pixie.ui.screens.PersonaEditorScreen
import app.pixie.ui.screens.PersonasScreen
import app.pixie.ui.screens.PersonasViewModel
import app.pixie.ui.screens.SettingsScreen
import app.pixie.ui.screens.SettingsViewModel
import app.pixie.ui.screens.ActivityScreen
import app.pixie.ui.screens.ActivityViewModel
import app.pixie.ui.screens.ApprovalsScreen
import app.pixie.ui.screens.ApprovalsViewModel
import app.pixie.ui.screens.CalendarScreen
import app.pixie.ui.screens.CompanionScreen
import app.pixie.ui.screens.CompanionViewModel
import app.pixie.ui.screens.GoalDetailScreen
import app.pixie.ui.screens.GoalsScreen
import app.pixie.ui.screens.GoalsViewModel
import app.pixie.ui.screens.ModulesScreen
import app.pixie.ui.screens.ModulesViewModel
import app.pixie.ui.screens.LocalScreen
import app.pixie.ui.screens.LocalViewModel
import app.pixie.ui.screens.BrowserOverlay
import app.pixie.ui.screens.MenuSheet
import app.pixie.ui.screens.HubViewModel
import app.pixie.ui.screens.MemoryScreen
import app.pixie.ui.screens.MemoryViewModel
import app.pixie.ui.screens.NoteEditorScreen
import app.pixie.ui.screens.NotesScreen
import app.pixie.ui.screens.NotesViewModel
import app.pixie.ui.screens.ProjectDetailScreen
import app.pixie.ui.screens.ProjectsScreen
import app.pixie.ui.screens.ProjectsViewModel
import app.pixie.ui.screens.TasksScreen
import app.pixie.ui.screens.LibraryScreen
import app.pixie.ui.screens.LibraryViewModel
import app.pixie.ui.screens.TasksViewModel
import app.pixie.ui.theme.Accents
import app.pixie.ui.theme.Pixie

@Composable
fun PixieRoot(app: PixieApp) {
    var showSplash by rememberSaveable { mutableStateOf(true) }
    Box(Modifier.fillMaxSize().background(Pixie.colors.bg)) {
        PixieNav(app, splashDone = !showSplash)
        BrowserOverlay(app)
        if (showSplash) SplashOverlay { showSplash = false }
    }
}

private val tabs = listOf(
    TabItem(PIcon.Chat, "Chat"),
    TabItem(PIcon.Tasks, "Aufgaben"),
    TabItem(PIcon.Check, "Ziele"),
    TabItem(PIcon.Grid, "Bibliothek"),
)

@Composable
private fun PixieNav(app: PixieApp, splashDone: Boolean) {
    val nav = rememberNavController()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val m = Pixie.motion
    val navBottom = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }

    // Benachrichtigungen können einen Bereich öffnen.
    val openReq by app.openRequest.collectAsState()
    androidx.compose.runtime.LaunchedEffect(openReq) {
        when (openReq) {
            "tasks" -> { tab = 1; nav.popBackStack("main", false) }
            "approvals" -> nav.navigate("approvals")
            "chat", "watch", "timesheet" -> { tab = 0; nav.popBackStack("main", false) }
            "local", "companion", "settings", "personas", "conversations", "notes", "projects", "memory", "modules", "activity" -> nav.navigate(openReq!!) { launchSingleTop = true }
        }
        if (openReq != null) app.openRequest.value = null
    }
    // Pixie oder die Einstellungen bitten um die Auswahl eines Ordners.
    val askFolder by app.folderRequest.collectAsState()
    androidx.compose.runtime.LaunchedEffect(askFolder) {
        if (!askFolder) return@LaunchedEffect
        app.folderRequest.value = false
        java.awt.EventQueue.invokeLater {
            val d = javax.swing.JFileChooser(java.io.File(System.getProperty("user.home"), "Downloads")).apply { dialogTitle = "Welchen Ordner darf Pixie benutzen?"; fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY; approveButtonText = "Freigeben" }
            if (d.showDialog(java.awt.Frame.getFrames().firstOrNull { it.isActive }, "Freigeben") == javax.swing.JFileChooser.APPROVE_OPTION) {
                val why = Folders.choose(app, d.selectedFile)
                android.widget.Toast.makeText(app, why ?: "Freigegeben: ${d.selectedFile.name}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    ShareHandler(
        app,
        onOpenChat = { nav.navigate("chat/$it?auto=true") },
        onNotes = { nav.navigate("notes") },
    )

    var crash by remember { mutableStateOf(CrashReporter.pending(app)) }
    val welcomed by app.prefs.welcomed.collectAsState()
    if (splashDone && crash != null) CrashSheet(crash!!) { CrashReporter.clear(app); crash = null }
    else if (splashDone && !welcomed) WelcomeSheet(app, onSettings = { nav.navigate("settings") }, onLocal = { nav.navigate("local") })

    // Esc geht eine Seite zurück.
    val here by nav.currentBackStackEntryAsState()
    BackHandler(enabled = here != null && here?.destination?.route != "main") { nav.popBackStack() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth >= 840.dp
    Row(Modifier.fillMaxSize()) {
    if (wide) SideBar(app, tab, here?.destination?.route, onTab = { tab = it; nav.popBackStack("main", false) }, onOpen = { r ->
        if (here?.destination?.route != r) { nav.popBackStack("main", false); nav.navigate(r) }
    })
    Box(Modifier.weight(1f).fillMaxSize().clipToBounds()) {
    SharedTransitionLayout {
        CompositionLocalProvider(LocalSharedScope provides this, LocalWide provides wide) {
            NavHost(
                nav, startDestination = "main",
                enterTransition = { if (m.reduce) EnterTransition.None else fadeIn(m.fade(300)) },
                exitTransition = { if (m.reduce) ExitTransition.None else fadeOut(m.fade(200)) },
                popEnterTransition = { PageMotion.enter(this, m) },
                popExitTransition = { PageMotion.exit(this, m, fromRightEdge = false) },
                predictivePopEnterTransition = { PageMotion.enter(this, m) },
                predictivePopExitTransition = { edge -> PageMotion.exit(this, m, PageMotion.isRightEdge(edge)) },
            ) {
                page("main") {
                    CompositionLocalProvider(LocalAnimScope provides this) {
                        MainScreen(
                            app, tab, { tab = it },
                            onOpenChat = { nav.navigate("chat/$it") },
                            onNavigate = { nav.navigate(it) },
                        )
                    }
                }
                page("chat/{id}?auto={auto}", arguments = listOf(navArgument("id") { type = NavType.StringType }, navArgument("auto") { type = NavType.BoolType; defaultValue = false })) { entry ->
                    val id = entry.arguments?.read { getStringOrNull("id") } ?: Defaults.MAIN_ID
                    val auto = entry.arguments?.read { getBooleanOrNull("auto") } ?: false
                    CompositionLocalProvider(LocalAnimScope provides this) {
                        val vm: ChatViewModel = viewModel(key = "chat-$id", factory = ChatViewModel.Factory(app, id))
                        Box(Modifier.fillMaxSize().sharedBounds("conv-$id")) {
                            ChatScreen(
                                vm, isMain = false, bottomReserved = navBottom,
                                onBack = { nav.popBackStack() },
                                onOpenSettings = { nav.navigate("settings") },
                                autoStart = auto,
                                onOpenApprovals = { nav.navigate("approvals") },
                            )
                        }
                    }
                }
                page("personas") {
                    CompositionLocalProvider(LocalAnimScope provides this) {
                        val vm: PersonasViewModel = appViewModel()
                        PersonasScreen(vm, navBottom + 24.dp, onOpen = { nav.navigate("persona/$it") }, onBack = { nav.popBackStack() })
                    }
                }
                page("settings") {
                    CompositionLocalProvider(LocalAnimScope provides this) {
                        val vm: SettingsViewModel = appViewModel()
                        SettingsScreen(vm, navBottom + 24.dp, onBack = { nav.popBackStack() }, onOpenLocal = { nav.navigate("local") })
                    }
                }
                page("memory") {
                    val vm: MemoryViewModel = appViewModel()
                    MemoryScreen(vm, onBack = { nav.popBackStack() })
                }
                page("projects") {
                    val vm: ProjectsViewModel = appViewModel()
                    ProjectsScreen(vm, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("project/$it") })
                }
                page("project/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                    val id = entry.arguments?.read { getStringOrNull("id") }.orEmpty()
                    val vm: ProjectsViewModel = appViewModel()
                    ProjectDetailScreen(vm, id, onBack = { nav.popBackStack() }, onOpenChat = { nav.navigate("chat/$it") }, onOpenNote = { nav.navigate("note/$it") })
                }
                page("notes") {
                    CompositionLocalProvider(LocalAnimScope provides this) {
                        val vm: NotesViewModel = appViewModel()
                        NotesScreen(vm, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("note/$it") })
                    }
                }
                page("note/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                    CompositionLocalProvider(LocalAnimScope provides this) {
                        val id = entry.arguments?.read { getStringOrNull("id") } ?: "new"
                        val vm: NotesViewModel = appViewModel()
                        NoteEditorScreen(vm, id, onClose = { nav.popBackStack() })
                    }
                }
                page("approvals") {
                    val vm: ApprovalsViewModel = appViewModel()
                    ApprovalsScreen(vm, onBack = { nav.popBackStack() })
                }
                page("activity") {
                    val vm: ActivityViewModel = appViewModel()
                    ActivityScreen(vm, onBack = { nav.popBackStack() })
                }
                page("conversations") {
                    val vm: ConversationsViewModel = appViewModel()
                    Box(Modifier.fillMaxSize()) {
                        ConversationsScreen(vm, 16.dp, onOpenMain = { nav.popBackStack("main", false) }, onOpen = { nav.navigate("chat/$it") }, onBack = { nav.popBackStack() })
                    }
                }
                page("files") {
                    val vm: LibraryViewModel = appViewModel()
                    LibraryScreen(vm, onBack = { nav.popBackStack() })
                }
                page("goals") {
                    val vm: GoalsViewModel = appViewModel()
                    GoalsScreen(vm, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("goal/$it") })
                }
                page("goal/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                    val vm: GoalsViewModel = appViewModel()
                    GoalDetailScreen(vm, entry.arguments?.read { getStringOrNull("id") }.orEmpty(), onBack = { nav.popBackStack() }, onOpenChat = { nav.navigate("chat/$it?auto=true") })
                }
                page("modules") {
                    val vm: ModulesViewModel = appViewModel()
                    ModulesScreen(vm, onBack = { nav.popBackStack() })
                }
                page("companion") {
                    val vm: CompanionViewModel = appViewModel()
                    CompanionScreen(vm, onBack = { nav.popBackStack() })
                }
                page("local") {
                    val vm: LocalViewModel = appViewModel()
                    LocalScreen(vm, onBack = { nav.popBackStack() })
                }
                page("calendar") { CalendarScreen(onBack = { nav.popBackStack() }) }
                page("persona/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                    val id = entry.arguments?.read { getStringOrNull("id") } ?: "new"
                    CompositionLocalProvider(LocalAnimScope provides this) {
                        val vm: PersonasViewModel = appViewModel()
                        PersonaEditorScreen(vm, id, onClose = { nav.popBackStack() })
                    }
                }
            }
        }
    }
    }
    }
    }
}

@Composable
private fun MainScreen(
    app: PixieApp,
    tab: Int,
    onTab: (Int) -> Unit,
    onOpenChat: (String) -> Unit,
    onNavigate: (String) -> Unit,
) {
    val m = Pixie.motion
    val navBottom = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val barSpace = if (LocalWide.current) 8.dp else 66.dp + 12.dp + navBottom + 10.dp

    val defaultPersona by app.prefs.defaultPersona.collectAsState()
    val personas by remember { app.repo.personas.observeAll() }.collectAsState(emptyList())
    val accent = Accents.byId(personas.firstOrNull { it.id == defaultPersona }?.accent ?: 0)

    val blurOk = true
    val haze = dev.chrisbanes.haze.rememberHazeState()
    var menu by rememberSaveable { mutableStateOf(false) }
    // Von den anderen Reitern führt Zurück erst zum Chat. Nur vom Chat aus verlässt man die App.
    BackHandler(enabled = tab != 0) { onTab(0) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (blurOk) Modifier.hazeSource(haze) else Modifier)) {
        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                if (m.reduce) fadeIn(m.fade()) togetherWith fadeOut(m.fade())
                else (fadeIn(m.fade(280)) + scaleIn(m.enter(320), initialScale = 0.985f)) togetherWith fadeOut(m.fade(160))
            },
            label = "tabs",
        ) { t ->
            when (t) {
                0 -> {
                    val vm: ChatViewModel = viewModel(key = "chat-main", factory = ChatViewModel.Factory(app, Defaults.MAIN_ID))
                    ChatScreen(vm, isMain = true, bottomReserved = barSpace, onBack = null, onOpenSettings = { onNavigate("settings") }, onOpenApprovals = { onNavigate("approvals") }, onMenu = if (LocalWide.current) null else ({ menu = true }))
                }
                1 -> {
                    val vm: TasksViewModel = appViewModel()
                    TasksScreen(vm, barSpace)
                }
                2 -> {
                    val vm: GoalsViewModel = appViewModel()
                    GoalsScreen(vm, onBack = null, onOpen = { onNavigate("goal/$it") }, bottomPad = barSpace)
                }
                else -> {
                    val vm: LibraryViewModel = appViewModel()
                    LibraryScreen(vm, onBack = null, bottomPad = barSpace)
                }
            }
        }
        }
        if (menu) {
            val hub: HubViewModel = appViewModel()
            MenuSheet(
                hub, onDismiss = { menu = false },
                onConversations = { onNavigate("conversations") }, onMemory = { onNavigate("memory") },
                onProjects = { onNavigate("projects") }, onNotes = { onNavigate("notes") },
                onPersonas = { onNavigate("personas") }, onSettings = { onNavigate("settings") },
                onApprovals = { onNavigate("approvals") },
                onCompanion = { onNavigate("companion") }, onModules = { onNavigate("modules") }, onActivity = { onNavigate("activity") }, onCalendar = { onNavigate("calendar") },
            )
        }
        AnimatedVisibility(
            visible = !LocalWide.current,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(m.spatial()) { it } + fadeIn(m.fade()),
            exit = slideOutVertically(m.fade(160)) { it } + fadeOut(m.fade(120)),
        ) {
            val pendingCount by remember { app.repo.actions.observePendingCount() }.collectAsState(0)
            PixieTabBar(
                tabs.mapIndexed { i, t -> t }, tab, onTab, accent,
                Modifier.navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 12.dp),
                haze = if (blurOk) haze else null,
            )
        }
    }
}
