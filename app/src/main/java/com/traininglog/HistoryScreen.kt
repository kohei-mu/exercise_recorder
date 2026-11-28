package com.traininglog

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun HomeScreen(model: TrainingViewModel, nav: NavHostController, history: History, settings: Settings, today: LocalDate) {
    val rows = history.byDate[today].orEmpty()
    val week = weekStart(today, settings.sunday)
    val applicable = history.activeDays.filter { it <= today }
    val weekly = applicable.count { it >= week }
    val monthly = applicable.count { it >= today.withDayOfMonth(1) }
    val previous = applicable.lastOrNull { it < today }
    var copying by rememberSaveable { mutableStateOf(false) }
    Page {
        Text(today.display(), style = MaterialTheme.typography.headlineMedium)
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.this_week), style = MaterialTheme.typography.labelLarge)
                        Text(if (settings.weeklyGoal > 0) stringResource(R.string.week_goal, weekly, settings.weeklyGoal)
                             else stringResource(R.string.day_count, weekly), style = MaterialTheme.typography.headlineSmall)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.monthly_active), style = MaterialTheme.typography.labelLarge)
                        Text(stringResource(R.string.day_count, monthly), style = MaterialTheme.typography.headlineSmall)
                    }
                }
                if (settings.weeklyGoal > 0) {
                    val progress = (weekly.toFloat() / settings.weeklyGoal).coerceAtMost(1f)
                    val animated by animateFloatAsState(progress, label = "weekly")
                    LinearProgressIndicator({ if (settings.animations) animated else progress }, Modifier.fillMaxWidth())
                    if (weekly >= settings.weeklyGoal) Text(stringResource(R.string.weekly_achieved))
                }
            }
        }
        HeatMap(history, settings, today, 26, nav::day)
        Panel {
            Heading(stringResource(R.string.today_results))
            TotalsText(History.totals(rows))
            if (rows.isEmpty()) Text(stringResource(R.string.empty_today))
        }
        rows.forEach { RecordCard(it) { nav.record(it.card.id) } }
        FilledAction(if (history.exercises.isEmpty()) stringResource(R.string.register_first) else stringResource(R.string.add_exercise_action)) {
            nav.navigate("add/" + today + if (history.exercises.isEmpty()) "?new=true" else "?new=false")
        }
        SecondaryAction(stringResource(R.string.reuse_previous_menu), previous != null) { copying = true }
        Spacer(Modifier.height(8.dp))
    }
    if (copying) CopyDialog(model, history, previous?.let(history::menu).orEmpty(), today, today, close = { copying = false })
}

@Composable
fun RecordCard(row: CardRecord, open: () -> Unit) {
    val plan = row.card.plannedReps
    Card(onClick = open, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Heading(row.exercise.name)
            if (plan.isEmpty()) TotalsText(Totals(row.sets.size.toLong(), row.reps))
            else Text(stringResource(R.string.card_progress, row.sets.size, plan.size, row.reps))
            if (plan.isNotEmpty()) Text(when {
                row.sets.size >= plan.size -> stringResource(R.string.plan_achieved)
                row.sets.isEmpty() -> stringResource(R.string.plan_only)
                else -> stringResource(R.string.record_in_progress)
            }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun Metric.title(): String = when (this) {
    Metric.SETS -> stringResource(R.string.set_count)
    Metric.REPS -> stringResource(R.string.rep_count)
    Metric.EXERCISES -> stringResource(R.string.exercise_count)
}

@Composable
fun HeatMap(history: History, settings: Settings, today: LocalDate, weeks: Int, open: (LocalDate) -> Unit) {
    val thisWeek = weekStart(today, settings.sunday)
    val first = thisWeek.minusWeeks(weeks.toLong() - 1)
    var selectedDate by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = selectedDate?.let(LocalDate::parse)?.takeIf { it in first..today } ?: today
    val value = history.activity[selected]?.value(settings.metric) ?: 0L
    val palette = if (LocalDark.current) listOf(0xFF28332C, 0xFF285638, 0xFF3A8050, 0xFF55AA6A, 0xFF83DA94)
        else listOf(0xFFEBEDF0, 0xFF9BE9A8, 0xFF40C463, 0xFF30A14E, 0xFF216E39)
    val listState = rememberLazyListState(weeks - 1)
    val weekdays = stringResource(if (settings.sunday) R.string.sun_first else R.string.mon_first).split(" ")
    Panel {
        Heading(stringResource(R.string.heat_title))
        Text(stringResource(R.string.heat_period, weeks, settings.metric.title()),
            style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.width(20.dp)) {
                Spacer(Modifier.height(20.dp))
                weekdays.forEach {
                    Box(Modifier.height(21.dp), contentAlignment = Alignment.CenterStart) {
                        Text(it, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                items((0 until weeks).toList()) { offset ->
                    val start = first.plusWeeks(offset.toLong())
                    val newMonth = (0L..6L).map(start::plusDays).firstOrNull { it.dayOfMonth == 1 && it <= today }
                    Column(Modifier.width(29.dp)) {
                        Box(Modifier.height(20.dp), contentAlignment = Alignment.CenterStart) {
                            if (newMonth != null) Text(stringResource(R.string.month_number, newMonth.monthValue),
                                style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                        repeat(7) { index ->
                            val date = start.plusDays(index.toLong())
                            val future = date > today
                            val totals = history.activity[date] ?: Totals()
                            val shade = intensity(totals.value(settings.metric), settings.metric)
                            val label = stringResource(R.string.heat_cell, date.display(), totals.sets, totals.reps, totals.exercises)
                            val shape = RoundedCornerShape(4.dp)
                            Box(Modifier.height(21.dp).fillMaxWidth().then(if (future) Modifier else Modifier
                                .clickable(role = Role.Button) { selectedDate = date.toString() }
                                .semantics { contentDescription = label; this.selected = selected == date }),
                                contentAlignment = Alignment.CenterStart) {
                                Box(Modifier.size(19.dp, 17.dp).clip(shape)
                                    .background(if (future) MaterialTheme.colorScheme.surface.copy(alpha = 0.2f) else Color(palette[shade]))
                                    .then(if (date == selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, shape) else Modifier))
                            }
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.heat_less), style = MaterialTheme.typography.labelSmall)
            palette.forEach { Box(Modifier.size(12.dp).clip(RoundedCornerShape(2.dp)).background(Color(it))) }
            Text(stringResource(R.string.heat_more), style = MaterialTheme.typography.labelSmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton({ selectedDate = selected.minusDays(1).toString() }, enabled = selected > first) { Text(stringResource(R.string.previous_day)) }
            Text(stringResource(R.string.heat_selected, selected.display(), value, settings.metric.title()), Modifier.weight(1f),
                textAlign = TextAlign.Center)
            TextButton({ selectedDate = selected.plusDays(1).toString() }, enabled = selected < today) { Text(stringResource(R.string.next_day)) }
        }
        SecondaryAction(stringResource(R.string.open_day)) { open(selected) }
    }
}

@Composable
fun CalendarScreen(nav: NavHostController, history: History, settings: Settings, today: LocalDate) {
    var monthText by rememberSaveable { mutableStateOf<String?>(null) }
    val month = monthText?.let(YearMonth::parse) ?: YearMonth.from(today)
    val first = weekStart(month.atDay(1), settings.sunday)
    val weekdays = stringResource(if (settings.sunday) R.string.sun_first else R.string.mon_first).split(" ")
    val selected = if (YearMonth.from(today) == month) today else month.atDay(1)
    Page {
        Panel {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextButton({ monthText = month.minusMonths(1).toString() }, enabled = month.year > 1 || month.monthValue > 1) { Text(stringResource(R.string.previous_month)) }
                Text(stringResource(R.string.calendar_month, month.year, month.monthValue), style = MaterialTheme.typography.titleMedium)
                TextButton({ monthText = month.plusMonths(1).toString() }, enabled = month < YearMonth.from(today)) { Text(stringResource(R.string.next_month)) }
            }
            Row(Modifier.fillMaxWidth()) {
                weekdays.forEach { Text(it, Modifier.weight(1f), textAlign = TextAlign.Center) }
            }
            repeat(6) { row ->
                Row(Modifier.fillMaxWidth()) {
                    repeat(7) { col ->
                        val date = first.plusDays((row * 7 + col).toLong())
                        if (YearMonth.from(date) != month) Spacer(Modifier.weight(1f))
                        else {
                            val active = date in history.activity
                            val label = if (active) stringResource(R.string.calendar_active, date.display()) else date.display()
                            val shape = RoundedCornerShape(8.dp)
                            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(shape)
                                .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .then(if (date == selected) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
                                .clickable(enabled = date <= today, role = Role.Button) { nav.day(date) }
                                .semantics { contentDescription = label; this.selected = selected == date },
                                contentAlignment = Alignment.Center) {
                                Text(date.dayOfMonth.toString(), color = if (date > today)
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f) else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
            SecondaryAction(stringResource(R.string.go_today)) { monthText = null }
            FilledAction(stringResource(R.string.open_selected, selected.display())) { nav.day(selected) }
        }
        Heading(stringResource(R.string.month_list))
        val dates = history.byDate.keys.filter { YearMonth.from(it) == month && it <= today }.sortedDescending()
        if (dates.isEmpty()) Text(stringResource(R.string.empty_month))
        dates.forEach { date ->
            val totals = history.activity[date] ?: Totals()
            SecondaryAction(stringResource(R.string.date_totals, date.display(), totals.sets, totals.reps)) { nav.day(date) }
        }
        HeatMap(history, settings, today, 52, nav::day)
    }
}

@Composable
fun DayScreen(model: TrainingViewModel, nav: NavHostController, history: History, today: LocalDate, date: LocalDate) {
    val rows = history.byDate[date].orEmpty()
    val menu = history.menu(date)
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var copying by rememberSaveable { mutableStateOf(false) }
    var saving by rememberSaveable { mutableStateOf(false) }
    Page {
        Panel {
            Heading(date.display())
            TotalsText(History.totals(rows))
            if (rows.isEmpty()) Text(stringResource(R.string.empty_day))
        }
        rows.forEach { row ->
            RecordCard(row) { nav.record(row.card.id) }
            if (row.sets.isNotEmpty()) Text(stringResource(R.string.actual_reps, row.actual.display()))
            TextButton({ deleting = row.card.id }) { Text(stringResource(R.string.delete_card)) }
        }
        FilledAction(if (rows.isEmpty()) stringResource(R.string.record_on_day) else stringResource(R.string.add_exercise), date <= today) { nav.add(date) }
        SecondaryAction(stringResource(R.string.reuse_day), menu.isNotEmpty()) { copying = true }
        SecondaryAction(stringResource(R.string.save_as_template), menu.isNotEmpty()) { saving = true }
        if (rows.isNotEmpty()) TextButton({ deleting = "" }) { Text(stringResource(R.string.delete_day)) }
    }
    if (copying) CopyDialog(model, history, menu, today, today, allowDate = true, excludedDate = date, close = { copying = false })
    if (saving) TemplateEditor(model, history, null, menu) { saving = false }
    deleting?.let { value ->
        val name = rows.find { it.card.id == value }?.exercise?.name.orEmpty()
        Confirm(if (value.isEmpty()) stringResource(R.string.delete_day) else name,
            stringResource(R.string.delete_records_confirm), { deleting = null }) {
            model.run { if (value.isEmpty()) deleteDay(date) else deleteCard(value) }
            deleting = null
        }
    }
}
