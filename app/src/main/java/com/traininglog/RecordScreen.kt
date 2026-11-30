package com.traininglog

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun RecordScreen(model: TrainingViewModel, history: History, settings: Settings, row: CardRecord) {
    val card = row.card
    val draft = history.drafts[card.id] ?: return
    val previous = history.previous(row.exercise.id, row.date)?.actual.orEmpty()
    val haptic = LocalHapticFeedback.current
    var dialog by rememberSaveable(card.id) { mutableStateOf("") }
    var selectedSet by rememberSaveable(card.id) { mutableStateOf<String?>(null) }
    var saving by remember(card.id) { mutableStateOf(false) }
    var discardBulk by rememberSaveable(card.id) { mutableStateOf(false) }
    var celebrate by remember(card.id) { mutableIntStateOf(0) }
    var visibleCelebration by remember(card.id) { mutableStateOf(false) }
    LaunchedEffect(celebrate) {
        if (celebrate > 0) {
            visibleCelebration = true
            delay(1400)
            visibleCelebration = false
        }
    }
    val canAdd = row.sets.size < 999
    val busy by model.busy.collectAsState()
    val editable = !saving && !busy
    fun change(value: Int, relative: Boolean = false) {
        if (editable) model.run { counter(card.id, draft.id, value, relative) }
    }
    fun finish(bulk: List<Int>? = null) {
        if (!editable) return
        saving = true
        model.run {
            try {
                val outcome = complete(card.id, draft.id, bulk, discardBulk, row.sets.size)
                if (outcome.saved) {
                    dialog = ""
                    if (settings.haptics) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (outcome.goal && settings.animations) celebrate++
                    outcome.earned.forEach { key ->
                        model.notifyBadge(badgeLabelResource(key))
                    }
                }
            } finally {
                saving = false
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(row.date.display(), color = MaterialTheme.colorScheme.primary)
            Text(row.exercise.name, style = MaterialTheme.typography.headlineMedium)
            Panel {
                Text(stringResource(R.string.previous, previous.display().ifBlank { stringResource(R.string.no_actual) }))
                if (previous.isNotEmpty()) SecondaryAction(stringResource(R.string.reuse_previous), editable) {
                    dialog = if (draft.manuallyEdited) "previousConfirm" else "previous"
                }
                Text(stringResource(R.string.card_progress, row.sets.size, card.plannedReps.size, row.reps))
                if (row.sets.size > card.plannedReps.size && card.plannedReps.isNotEmpty()) {
                    Text(stringResource(R.string.extra_sets, row.sets.size - card.plannedReps.size))
                }
                if (card.plannedReps.isNotEmpty() && row.sets.size >= card.plannedReps.size) Text(stringResource(R.string.plan_achieved))
                AnimatedVisibility(visibleCelebration) {
                    Text(stringResource(R.string.plan_celebration), color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ dialog = "plan" }, enabled = editable) { Text(stringResource(R.string.edit_plan)) }
                    TextButton({
                        if (draft.manuallyEdited) dialog = "mode" else model.run { switchMode(card.id, draft.id, false) }
                    }, enabled = editable) {
                        Text(if (draft.mode == Mode.PRESET) stringResource(R.string.switch_counter) else stringResource(R.string.switch_preset))
                    }
                }
            }
            Panel {
                Text(stringResource(R.string.current_reps))
                val decrement = stringResource(R.string.decrement_reps)
                val increment = stringResource(R.string.increment_reps)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton({ change(-1, true) }, enabled = editable && draft.currentReps > 0,
                        modifier = Modifier.size(56.dp).semantics { contentDescription = decrement }) { Text("−") }
                    TextButton({ dialog = "number" }, enabled = editable) {
                        Text(stringResource(R.string.counter_value, draft.currentReps),
                            style = MaterialTheme.typography.displaySmall)
                    }
                    OutlinedButton({ change(1, true) }, enabled = editable && draft.currentReps < 9999,
                        modifier = Modifier.size(56.dp).semantics { contentDescription = increment }) { Text("+") }
                }
                Text(stringResource(R.string.tap_number), style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf(5, 10, 15, 20, 30) + previous.distinct().take(12)).distinct().forEach { value ->
                        AssistChip({ change(value) }, { Text(value.toString()) }, enabled = editable)
                    }
                }
            }
            if (row.sets.isNotEmpty() || card.plannedReps.isNotEmpty()) Panel {
                Heading(stringResource(R.string.set_list))
                row.sets.forEachIndexed { index, set ->
                    TextButton({
                        selectedSet = set.id
                        dialog = "set"
                    }, enabled = editable) { Text(stringResource(R.string.set_done, index + 1, set.reps)) }
                }
                val remaining = card.plannedReps.drop(row.sets.size)
                if (remaining.isNotEmpty()) {
                    Text(stringResource(R.string.plan_remaining, remaining.size, remaining.display()))
                }
                if (row.sets.isNotEmpty()) SecondaryAction(stringResource(R.string.undo_last), editable) {
                    selectedSet = row.sets.last().id
                    dialog = "remove"
                }
            }
            SecondaryAction(stringResource(R.string.bulk_record), canAdd && editable) {
                discardBulk = false
                dialog = if (draft.manuallyEdited) "bulkConfirm" else "bulk"
            }
        }
        Surface(tonalElevation = 3.dp) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (draft.mode == Mode.COUNTER) Button({ change(1, true) },
                    Modifier.fillMaxWidth().heightIn(min = 64.dp), enabled = editable && canAdd && draft.currentReps < 9999) {
                    Text("+1", style = MaterialTheme.typography.headlineSmall)
                }
                FilledAction(stringResource(R.string.complete_set), editable && canAdd && draft.currentReps > 0) { finish() }
            }
        }
    }
    val close = { dialog = "" }
    when (dialog) {
        "number" -> NumberDialog(stringResource(R.string.current_reps), draft.currentReps, 0..9999, close) { change(it); close() }
        "mode" -> Confirm(stringResource(R.string.change_mode), stringResource(R.string.discard_mode), close) {
            model.run { switchMode(card.id, draft.id, true) }
            close()
        }
        "plan" -> PlanEditor(stringResource(R.string.edit_plan), card.plannedReps, previous = previous, onDismiss = close) { values ->
            model.run { plan(card.id, values) }
            close()
        }
        "previous", "previousConfirm" -> {
            val discard = dialog == "previousConfirm"
            val message = if (discard) R.string.discard_previous else R.string.replace_with_previous
            Confirm(stringResource(R.string.reuse_previous), stringResource(message), close) {
                model.run {
                    if (plan(card.id, previous, remainingOnly = true, discard = discard)) close()
                    else dialog = "previousConfirm"
                }
            }
        }
        "bulkConfirm" -> Confirm(stringResource(R.string.bulk_record), stringResource(R.string.discard_bulk), close) {
            model.run { resetDraft(card.id, draft.id) }
            discardBulk = true
            dialog = "bulk"
        }
        "bulk" -> PlanEditor(stringResource(R.string.bulk_record), card.plannedReps.drop(row.sets.size), minimum = 1,
            max = 999 - row.sets.size, previous = previous.drop(row.sets.size), onDismiss = close) { finish(it) }
        "set" -> row.sets.find { it.id == selectedSet }?.let { set ->
            AlertDialog(close, title = { Text(stringResource(R.string.set_done, row.sets.indexOf(set) + 1, set.reps)) },
                text = {
                    Column {
                        SecondaryAction(stringResource(R.string.edit_reps)) { dialog = "edit" }
                        SecondaryAction(stringResource(R.string.delete_set)) { dialog = "remove" }
                    }
                }, confirmButton = { TextButton(close) { Text(stringResource(R.string.close)) } })
        }
        "edit" -> row.sets.find { it.id == selectedSet }?.let { set ->
            NumberDialog(stringResource(R.string.edit_reps), set.reps, 1..9999, close) {
                model.run { editSet(set.id, it) }
                close()
            }
        }
        "remove" -> row.sets.find { it.id == selectedSet }?.let { set ->
            Confirm(stringResource(R.string.delete_set), stringResource(R.string.remove_set, row.sets.indexOf(set) + 1, set.reps), close) {
                model.run { editSet(set.id, null) }
                close()
            }
        }
    }
}
