package com.traininglog

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

fun badgeLabelResource(key: String): Int = when (key) {
    "first_day" -> R.string.badge_first_day
    "days_7" -> R.string.badge_days_7
    "days_30" -> R.string.badge_days_30
    "days_100" -> R.string.badge_days_100
    "sets_100" -> R.string.badge_sets_100
    "sets_500" -> R.string.badge_sets_500
    "sets_1000" -> R.string.badge_sets_1000
    else -> R.string.badge_streak_7
}

@Composable
private fun Period.title() = when (this) {
    Period.WEEK -> stringResource(R.string.this_week)
    Period.MONTH -> stringResource(R.string.this_month)
    Period.DAYS30 -> stringResource(R.string.past_30_days)
    Period.YEAR -> stringResource(R.string.this_year)
    Period.ALL -> stringResource(R.string.all_time)
}

@Composable
fun StatsScreen(history: History, settings: Settings, today: LocalDate, initialExercise: String? = null) {
    var period by rememberSaveable { mutableStateOf(Period.MONTH) }
    var selected by rememberSaveable { mutableStateOf(initialExercise.orEmpty()) }
    val begin = period.start(today, settings.sunday)
    val cards = history.cards.filter { it.date in begin..today && it.sets.isNotEmpty() }
    val filtered = cards.filter { selected.isEmpty() || it.exercise.id == selected }
    val exercise = history.exercises[selected]
    val activity = filtered.groupBy { it.date }
    val allDays = history.activeDays.filter { it <= today }
    Page {
        if (exercise != null) Heading(exercise.name)
        Choices(stringResource(R.string.period), period, Period.entries, { it.title() }) { period = it }
        if (initialExercise == null) {
            Choices(stringResource(R.string.selected_exercise), selected, listOf("") + history.exercises.values.sortedBy { it.normalizedName }.map { it.id },
                { history.exercises[it]?.name ?: stringResource(R.string.all_exercises) }) { selected = it }
        }
        Panel {
            Heading(stringResource(R.string.period_totals))
            Text(stringResource(R.string.activity_count, activity.size))
            TotalsText(History.totals(filtered))
        }
        if (selected.isEmpty()) {
            Panel {
                Heading(stringResource(R.string.exercise_totals))
                if (cards.isEmpty()) Text(stringResource(R.string.empty_period))
                cards.groupBy { it.exercise.id }.values.sortedBy { it.first().exercise.normalizedName }.forEach {
                    Text(it.first().exercise.name, style = MaterialTheme.typography.titleSmall)
                    TotalsText(History.totals(it))
                }
            }
            Panel {
                Heading(stringResource(R.string.streak_title))
                Text(stringResource(R.string.streaks, currentStreak(allDays.toSet(), today), longestStreak(allDays)))
                Heading(stringResource(R.string.achievements))
                badges(history, today).forEach {
                    val label = stringResource(badgeLabelResource(it.key))
                    Text(if (it.earned) stringResource(R.string.badge_complete, label)
                        else stringResource(R.string.badge_progress, label, it.value, it.target))
                }
            }
        } else {
            val maximum = activity.values.maxOfOrNull { it.sumOf(CardRecord::reps) } ?: 0L
            val previous = history.previous(selected, today.plusDays(1))
            Panel {
                Heading(stringResource(R.string.exercise_results))
                if (previous != null) {
                    Text(stringResource(R.string.last_used, previous.date.display()))
                    Text(stringResource(R.string.previous, previous.actual.display()))
                } else Text(stringResource(R.string.no_actual))
                Text(stringResource(R.string.daily_best, maximum))
                Text(stringResource(R.string.set_best, filtered.maxOfOrNull { row -> row.sets.maxOf { it.reps } } ?: 0))
                Text(stringResource(R.string.lifetime))
                TotalsText(History.totals(history.byExercise[selected].orEmpty().filter { it.date <= today }))
            }
            Panel {
                Heading(stringResource(R.string.daily_reps))
                if (activity.isEmpty()) Text(stringResource(R.string.empty_period))
                activity.toSortedMap(reverseOrder()).forEach { (date, data) ->
                    val total = data.sumOf(CardRecord::reps)
                    Text(stringResource(R.string.rep_bar, date.display(), total))
                    LinearProgressIndicator({ total.toFloat() / maximum }, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(model: TrainingViewModel, settings: Settings, history: History, busy: Boolean) {
    var edit by rememberSaveable { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Backup?>(null) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) model.exclusive {
            model.backup.export(uri)
            model.notify(R.string.backup_saved)
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.exclusive { pending = model.backup.read(uri) }
    }
    fun update(transform: (Settings) -> Settings) {
        model.run { saveSettings(transform(this.settings.values.first())) }
    }
    Page {
        Panel {
            Heading(stringResource(R.string.appearance))
            Choices(stringResource(R.string.theme), settings.theme, Theme.entries, {
                when (it) {
                    Theme.SYSTEM -> stringResource(R.string.theme_system)
                    Theme.LIGHT -> stringResource(R.string.theme_light)
                    Theme.DARK -> stringResource(R.string.theme_dark)
                }
            }) { selected -> update { it.copy(theme = selected) } }
            Choices(stringResource(R.string.week_start), settings.sunday, listOf(false, true), { if (it) stringResource(R.string.sunday) else stringResource(R.string.monday) }) { selected ->
                update { it.copy(sunday = selected) }
            }
            Choices(stringResource(R.string.heat_metric), settings.metric, Metric.entries, { it.title() }) { selected ->
                update { it.copy(metric = selected) }
            }
            SecondaryAction(stringResource(R.string.goal_setting, if (settings.weeklyGoal == 0) stringResource(R.string.disabled)
                else stringResource(R.string.day_count, settings.weeklyGoal)), !busy) { edit = "goal" }
        }
        Panel {
            Heading(stringResource(R.string.record))
            SecondaryAction(stringResource(R.string.default_reps, settings.reps), !busy) { edit = "reps" }
            SecondaryAction(stringResource(R.string.default_sets, settings.sets), !busy) { edit = "sets" }
            OptionCheckbox(stringResource(R.string.haptics), settings.haptics) { selected -> update { it.copy(haptics = selected) } }
            OptionCheckbox(stringResource(R.string.animations), settings.animations) { selected -> update { it.copy(animations = selected) } }
        }
        Panel {
            Heading(stringResource(R.string.backup_title))
            Text(stringResource(R.string.backup_information))
            FilledAction(stringResource(R.string.create_backup), !busy) {
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))
                create.launch("training-log-backup-" + stamp + ".json")
            }
            SecondaryAction(stringResource(R.string.restore_backup_from), !busy) { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(R.string.version, BuildConfig.VERSION_NAME))
        }
    }
    val close = { edit = null }
    when (edit) {
        "goal" -> NumberDialog(stringResource(R.string.edit_week_goal), settings.weeklyGoal, 0..7, close) { value ->
            update { it.copy(weeklyGoal = value) }; close()
        }
        "reps" -> NumberDialog(stringResource(R.string.initial_reps), settings.reps, 1..9999, close) { value ->
            update { it.copy(reps = value) }; close()
        }
        "sets" -> NumberDialog(stringResource(R.string.initial_sets), settings.sets, 1..999, close) { value ->
            update { it.copy(sets = value) }; close()
        }
    }
    pending?.let { read ->
        Confirm(stringResource(R.string.restore_backup), if (history.records == Records.Empty)
            stringResource(R.string.restore_replace)
        else stringResource(R.string.restore_replace_existing),
            { pending = null }) {
            pending = null
            model.exclusive(restore = true) {
                model.backup.restore(read)
                model.notify(R.string.backup_restored)
            }
        }
    }
}
