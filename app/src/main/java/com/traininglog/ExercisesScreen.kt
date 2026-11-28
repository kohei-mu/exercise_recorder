package com.traininglog

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import java.time.LocalDate

private fun History.recent(before: LocalDate): List<CardRecord> = byExercise.keys.mapNotNull { previous(it, before) }
    .sortedWith(compareByDescending<CardRecord> { it.date }.thenByDescending { row -> row.sets.maxOf { it.completedAt } })

@Composable
fun ExerciseScreen(model: TrainingViewModel, nav: NavHostController, history: History, today: LocalDate) {
    var query by rememberSaveable { mutableStateOf("") }
    var archived by rememberSaveable { mutableStateOf(false) }
    var recentFirst by rememberSaveable { mutableStateOf(true) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var archiveId by rememberSaveable { mutableStateOf<String?>(null) }
    val ranking = remember(history, today) { history.recent(today.plusDays(1)).mapIndexed { i, row -> row.exercise.id to i }.toMap() }
    val matches = history.exercises.values.filter { it.archived == archived &&
        (it.name.contains(query, true) || it.category?.contains(query, true) == true) }
        .sortedWith(compareBy<Exercise> { if (recentFirst) ranking[it.id] ?: Int.MAX_VALUE else 0 }
            .thenBy { it.normalizedName })
    Page {
        FilledAction(stringResource(R.string.new_exercise)) { editing = "" }
        SecondaryAction(stringResource(R.string.templates)) { nav.navigate("templates") }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.search_exercises)) })
        OptionCheckbox(stringResource(R.string.recent_sort), recentFirst) { recentFirst = it }
        OptionCheckbox(stringResource(R.string.show_archived), archived) { archived = it }
        if (matches.isEmpty()) Text(stringResource(R.string.no_matching_exercise))
        matches.forEach { exercise ->
            Panel {
                Heading(exercise.name)
                exercise.category?.let { Text(it) }
                history.previous(exercise.id, today.plusDays(1))?.let { Text(stringResource(R.string.last_used, it.date.display())) }
                Row {
                    TextButton({ nav.navigate("exercise/" + exercise.id) }) { Text(stringResource(R.string.details)) }
                    TextButton({ editing = exercise.id }) { Text(stringResource(R.string.edit)) }
                    TextButton({ archiveId = exercise.id }) {
                        Text(if (exercise.archived) stringResource(R.string.unarchive) else stringResource(R.string.archive))
                    }
                }
            }
        }
    }
    editing?.let { key ->
        ExerciseForm(history.exercises[key], { editing = null }) { name, category, note, reps, sets ->
            model.run {
                saveExercise(key.ifEmpty { null }, name, category, note, reps, sets)
                editing = null
            }
        }
    }
    archiveId?.let(history.exercises::get)?.let { exercise ->
        Confirm(exercise.name, if (exercise.archived) stringResource(R.string.unarchive_confirm)
        else stringResource(R.string.archive_confirm), { archiveId = null }) {
            model.run { archive(exercise.id, !exercise.archived) }
            archiveId = null
        }
    }
}

@Composable
fun ExerciseForm(exercise: Exercise?, close: () -> Unit, save: (String, String, String, Int?, Int?) -> Unit) {
    var name by rememberSaveable { mutableStateOf(exercise?.name.orEmpty()) }
    var category by rememberSaveable { mutableStateOf(exercise?.category.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(exercise?.note.orEmpty()) }
    var reps by rememberSaveable { mutableStateOf(exercise?.defaultReps?.toString().orEmpty()) }
    var sets by rememberSaveable { mutableStateOf(exercise?.defaultSetCount?.toString().orEmpty()) }
    val valid = name.trim().length in 1..80 && category.trim().length <= 40 && note.trim().length <= 1000 &&
        (reps.isBlank() || reps.toIntOrNull() in 1..9999) && (sets.isBlank() || sets.toIntOrNull() in 1..999)
    AlertDialog(close, title = { Text(if (exercise == null) stringResource(R.string.register_exercise) else stringResource(R.string.edit_exercise)) }, text = {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.exercise_name)) }, singleLine = true)
            OutlinedTextField(category, { category = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.optional_category)) }, singleLine = true)
            OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.optional_note)) }, maxLines = 4)
            IntField(stringResource(R.string.optional_reps), reps, { reps = it })
            IntField(stringResource(R.string.optional_sets), sets, { sets = it })
        }
    }, dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } }, confirmButton = {
        Button({ save(name, category, note, reps.toIntOrNull(), sets.toIntOrNull()) }, enabled = valid) { Text(stringResource(R.string.save)) }
    })
}

@Composable
fun AddScreen(model: TrainingViewModel, nav: NavHostController, history: History, settings: Settings, date: LocalDate, startNew: Boolean = false) {
    var query by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(startNew) }
    var copying by rememberSaveable { mutableStateOf<String?>(null) }
    val previousDay = history.activeDays.lastOrNull { it < date }
    val candidates = history.exercises.values.filter { !it.archived && (it.name.contains(query, true) ||
        it.category?.contains(query, true) == true) }.sortedBy { it.normalizedName }
    val recent = history.recent(date.plusDays(1)).filter { row -> candidates.any { it.id == row.exercise.id } }.take(5)
    val today by model.today.collectAsState()
    fun select(exercise: String) = model.run { nav.record(add(date, exercise, settings)) }
    Page {
        Heading(date.display())
        FilledAction(stringResource(R.string.new_exercise), date <= today) { creating = true }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.search_exercises)) }, singleLine = true)
        if (recent.isNotEmpty()) {
            Heading(stringResource(R.string.recent_exercises))
            recent.forEach { row -> ExerciseOption(row.exercise, history, date, today) { select(row.exercise.id) } }
        }
        Heading(stringResource(R.string.registered_exercises))
        if (candidates.isEmpty()) Text(stringResource(R.string.no_matching_exercise))
        candidates.forEach { exercise -> ExerciseOption(exercise, history, date, today) { select(exercise.id) } }
        Heading(stringResource(R.string.reuse_menu))
        SecondaryAction(stringResource(R.string.reuse_previous_menu), previousDay != null && date <= today) { copying = "" }
        history.records.templates.sortedBy { it.name }.forEach {
            SecondaryAction(it.name, date <= today) { copying = it.id }
        }
        TextButton({ nav.navigate("templates") }) { Text(stringResource(R.string.manage_templates)) }
    }
    if (creating) ExerciseForm(null, { creating = false }) { name, category, note, reps, sets ->
        model.run {
            val exercise = saveExercise(null, name, category, note, reps, sets)
            val card = add(date, exercise, settings)
            creating = false
            nav.record(card)
        }
    }
    copying?.let { template ->
        val source = if (template.isEmpty()) previousDay?.let(history::menu).orEmpty() else templateMenu(history, template)
        CopyDialog(model, history, source, date, today, close = { copying = null }) { nav.day(date) }
    }
}

@Composable
private fun ExerciseOption(exercise: Exercise, history: History, date: LocalDate, today: LocalDate, select: () -> Unit) {
    val previous = history.previous(exercise.id, date)?.actual.orEmpty()
    OutlinedButton(select, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = date <= today) {
        Column(Modifier.fillMaxWidth()) {
            Text(exercise.name)
            if (previous.isNotEmpty()) Text(stringResource(R.string.previous, previous.display()),
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

fun templateMenu(history: History, template: String): Map<String, List<Int>> =
    history.records.templateExercises.filter { it.templateId == template }.sortedWith(compareBy({ it.position }, { it.id }))
        .associate { it.exerciseId to it.plannedReps }

@Composable
fun CopyDialog(model: TrainingViewModel, history: History, source: Map<String, List<Int>>,
               initial: LocalDate, today: LocalDate, allowDate: Boolean = false, excludedDate: LocalDate? = null,
               close: () -> Unit, copied: () -> Unit = {}) {
    var dateText by rememberSaveable { mutableStateOf(initial.toString()) }
    var replace by rememberSaveable { mutableStateOf(false) }
    var restore by rememberSaveable { mutableStateOf(false) }
    var discard by rememberSaveable { mutableStateOf(false) }
    val parsed = runCatching { LocalDate.parse(dateText) }.getOrNull()
    val date = parsed?.takeIf { it <= today && it.year in 1..9999 && it != excludedDate }
    val target = if (date == null) emptyList() else history.byDate[date].orEmpty()
    val edited = replace && target.any { it.exercise.id in source && it.draft?.manuallyEdited == true }
    val archived = source.keys.any { history.exercises[it]?.archived == true && target.none { row -> row.exercise.id == it } }
    AlertDialog(close, title = { Text(stringResource(R.string.copy_to_plan)) }, text = {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            if (allowDate) OutlinedTextField(dateText, { dateText = it }, label = { Text(stringResource(R.string.copy_date)) },
                singleLine = true) else Text(initial.display())
            if (parsed != null && parsed == excludedDate) Text(stringResource(R.string.copy_different_day))
            if (parsed != null && parsed > today) Text(stringResource(R.string.copy_future_day))
            source.forEach { (exercise, plan) ->
                Text(stringResource(R.string.plan_preview, history.exercises[exercise]?.name.orEmpty(), plan.display()))
            }
            OptionCheckbox(stringResource(R.string.replace_remaining), replace) { replace = it }
            if (edited) OptionCheckbox(stringResource(R.string.discard_draft), discard) { discard = it }
            if (archived) {
                Text(stringResource(R.string.archived_default))
                OptionCheckbox(stringResource(R.string.restore_archived), restore) { restore = it }
            }
        }
    }, dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } }, confirmButton = {
        Button({
            model.run {
                val summary = copy(requireNotNull(date), source, replace, discard, restore)
                model.notify(R.string.copy_result, summary.added, summary.replaced, summary.skipped, summary.excluded)
                close()
                copied()
            }
        }, enabled = date != null && source.isNotEmpty() && (!edited || discard)) { Text(stringResource(R.string.copy)) }
    })
}

@Composable
fun TemplateScreen(model: TrainingViewModel, history: History) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    Page {
        FilledAction(stringResource(R.string.create_template)) { editing = "" }
        if (history.records.templates.isEmpty()) Text(stringResource(R.string.empty_templates))
        history.records.templates.sortedBy { it.name }.forEach {
            Panel {
                Heading(it.name)
                templateMenu(history, it.id).forEach { (exercise, plan) ->
                    Text(stringResource(R.string.plan_preview, history.exercises[exercise]?.name.orEmpty(), plan.display()))
                }
                Row {
                    TextButton({ editing = it.id }) { Text(stringResource(R.string.edit)) }
                    TextButton({ removing = it.id }) { Text(stringResource(R.string.delete)) }
                }
            }
        }
    }
    editing?.let { key ->
        TemplateEditor(model, history, key.ifEmpty { null }, templateMenu(history, key)) { editing = null }
    }
    removing?.let { key ->
        Confirm(stringResource(R.string.delete_template), stringResource(R.string.delete_template_confirm), { removing = null }) {
            model.run { deleteTemplate(key) }
            removing = null
        }
    }
}

@Composable
fun TemplateEditor(model: TrainingViewModel, history: History, templateId: String?,
                   initial: Map<String, List<Int>>, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(history.records.templates.find { it.id == templateId }?.name.orEmpty()) }
    var ids by rememberSaveable { mutableStateOf<List<String>>(ArrayList(initial.keys)) }
    var plans by rememberSaveable {
        mutableStateOf<List<String>>(ArrayList(initial.values.map { it.joinToString(",") }))
    }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val source = ids.mapIndexed { index, key -> key to plans[index].split(',').mapNotNull(String::toIntOrNull) }.toMap()
    fun move(index: Int, to: Int) {
        ids = ArrayList(ids).apply { add(to, removeAt(index)) }
        plans = ArrayList(plans).apply { add(to, removeAt(index)) }
    }
    when {
        choosing -> AlertDialog({ choosing = false }, title = { Text(stringResource(R.string.add_exercise)) }, text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                val eligible = history.exercises.values.filter { !it.archived && it.id !in ids }.sortedBy { it.normalizedName }
                if (eligible.isEmpty()) Text(stringResource(R.string.no_eligible_exercise))
                eligible.forEach { ex ->
                    TextButton({ choosing = false; editing = ex.id }) { Text(ex.name) }
                }
            }
        }, confirmButton = { TextButton({ choosing = false }) { Text(stringResource(R.string.close)) } })
        editing != null -> {
            val key = requireNotNull(editing)
            val ex = history.exercises.getValue(key)
            val preferences by model.settings.collectAsState()
            PlanEditor(ex.name, source[key] ?: List(ex.defaultSetCount ?: preferences.sets) { ex.defaultReps ?: preferences.reps },
                onDismiss = { editing = null }) { values ->
                val index = ids.indexOf(key)
                if (index < 0) {
                    ids = ArrayList(ids + key)
                    plans = ArrayList(plans + values.joinToString(","))
                } else plans = ArrayList(plans).apply { set(index, values.joinToString(",")) }
                editing = null
            }
        }
        else -> AlertDialog(close, title = { Text(stringResource(R.string.save_template)) }, text = {
            Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.template_name)) }, singleLine = true)
                ids.forEachIndexed { index, key ->
                    Text(history.exercises[key]?.name.orEmpty(), style = MaterialTheme.typography.titleSmall)
                    Text(source[key].orEmpty().display())
                    Row {
                        TextButton({ move(index, index - 1) }, enabled = index > 0) { Text(stringResource(R.string.move_up)) }
                        TextButton({ move(index, index + 1) }, enabled = index < ids.lastIndex) { Text(stringResource(R.string.move_down)) }
                        TextButton({ editing = key }) { Text(stringResource(R.string.edit)) }
                        TextButton({
                            ids = ArrayList(ids).apply { removeAt(index) }
                            plans = ArrayList(plans).apply { removeAt(index) }
                        }) { Text(stringResource(R.string.delete)) }
                    }
                }
                SecondaryAction(stringResource(R.string.add_exercise)) { choosing = true }
            }
        }, dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } }, confirmButton = {
            Button({
                model.run {
                    saveTemplate(templateId, name, source)
                    close()
                }
            }, enabled = name.trim().length in 1..80 && ids.isNotEmpty()) { Text(stringResource(R.string.save)) }
        })
    }
}
