package com.traininglog

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.NavHostController
import androidx.navigation.compose.*
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        setContent {
            val model: TrainingViewModel = viewModel()
            TrainingApp(model) { darkTheme ->
                insets.isAppearanceLightStatusBars = !darkTheme
                insets.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
}

private val light = lightColorScheme(
    primary = Color(0xFF256141), onPrimary = Color.White, primaryContainer = Color(0xFFCFEED7),
    onPrimaryContainer = Color(0xFF10432B), secondary = Color(0xFF506655),
    background = Color(0xFFF5F8F3), surface = Color(0xFFFAFCF8), surfaceVariant = Color(0xFFE3EBE1)
)
private val dark = darkColorScheme(
    primary = Color(0xFF9ED4AD), onPrimary = Color(0xFF143822), primaryContainer = Color(0xFF245035),
    onPrimaryContainer = Color(0xFFC7F2D0), background = Color(0xFF101712),
    surface = Color(0xFF171F19), surfaceVariant = Color(0xFF303E33)
)
val LocalDark = compositionLocalOf { false }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrainingApp(model: TrainingViewModel, systemBars: (Boolean) -> Unit) {
    val history by model.history.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val today by model.today.collectAsStateWithLifecycle()
    val ready by model.ready.collectAsStateWithLifecycle()
    val failed by model.recoveryFailed.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val isDark = settings.theme == Theme.DARK || settings.theme == Theme.SYSTEM && isSystemInDarkTheme()
    SideEffect { systemBars(isDark) }
    val navigation = rememberNavController()
    val entry by navigation.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: "home"
    val locale = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model) {
        for (notice in model.notices) {
            val args = notice.label?.let { listOf(locale.getString(it)) } ?: notice.args
            snackbar.showSnackbar(locale.getString(notice.resource, *args.toTypedArray()))
        }
    }
    val tabs = listOf("home" to stringResource(R.string.home), "exercises" to stringResource(R.string.exercises),
        "history" to stringResource(R.string.history), "stats" to stringResource(R.string.stats))
    val title = tabs.find { it.first == route }?.second ?: when (route.substringBefore('/')) {
        "record" -> stringResource(R.string.record_title)
        "day" -> stringResource(R.string.daily_record)
        "add" -> stringResource(R.string.add_exercise)
        "templates" -> stringResource(R.string.templates)
        "exercise" -> stringResource(R.string.exercise_details)
        "settings" -> stringResource(R.string.settings)
        else -> stringResource(R.string.app_name)
    }
    CompositionLocalProvider(LocalDark provides isDark) {
        MaterialTheme(colorScheme = if (isDark) dark else light) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        title = { Text(if (route == "home") stringResource(R.string.app_name) else title) },
                        navigationIcon = {
                            if (tabs.none { it.first == route }) TextButton({ navigation.popBackStack() }) {
                                Text(stringResource(R.string.back))
                            }
                        },
                        actions = {
                            if (route == "home" && ready) TextButton({ navigation.navigate("settings") }) {
                                Text(stringResource(R.string.settings))
                            }
                        }
                    )
                },
                bottomBar = {
                    if (ready && tabs.any { it.first == route }) NavigationBar {
                        tabs.forEachIndexed { index, (target, label) ->
                            NavigationBarItem(
                                selected = route == target,
                                onClick = {
                                    navigation.navigate(target) {
                                        popUpTo("home") { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Text(listOf("⌂", "▤", "▦", "▥")[index]) },
                                label = { Text(label) }
                            )
                        }
                    }
                },
                snackbarHost = { SnackbarHost(snackbar) }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    if (!ready) {
                        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (failed) {
                                Text(stringResource(R.string.recovery_error))
                                Button(model::recover) { Text(stringResource(R.string.retry)) }
                            } else CircularProgressIndicator()
                        }
                    } else {
                        NavHost(navigation, startDestination = "home") {
                            composable("home") { HomeScreen(model, navigation, history, settings, today) }
                            composable("exercises") { ExerciseScreen(model, navigation, history, today) }
                            composable("history") { CalendarScreen(navigation, history, settings, today) }
                            composable("stats") { StatsScreen(history, settings, today) }
                            composable("exercise/{exercise}") {
                                StatsScreen(history, settings, today, it.arguments?.getString("exercise"))
                            }
                            composable("record/{card}") {
                                val card = history.cards.find { row -> row.card.id == it.arguments?.getString("card") }
                                if (card != null) RecordScreen(model, history, settings, card)
                                else Page { Text(stringResource(R.string.no_record)) }
                            }
                            composable("day/{date}") {
                                DayScreen(model, navigation, history, today, LocalDate.parse(it.arguments!!.getString("date")))
                            }
                            composable("add/{date}?new={new}", arguments = listOf(navArgument("new") { type = NavType.BoolType; defaultValue = false })) {
                                AddScreen(model, navigation, history, settings, LocalDate.parse(it.arguments!!.getString("date")), it.arguments?.getBoolean("new") == true)
                            }
                            composable("templates") { TemplateScreen(model, history) }
                            composable("settings") { SettingsScreen(model, settings, history, busy) }
                        }
                    }
                }
            }
        }
    }
}

fun NavHostController.record(id: String) { navigate("record/" + id) }
fun NavHostController.day(date: LocalDate) { navigate("day/" + date) }
fun NavHostController.add(date: LocalDate) { navigate("add/" + date) }
