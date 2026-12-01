package com.traininglog

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
}

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
fun Heading(title: String) = Text(title, style = MaterialTheme.typography.titleLarge)

@Composable
fun FilledAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled) { Text(label) }
}

@Composable
fun SecondaryAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled) { Text(label) }
}

@Composable
fun Confirm(title: String, message: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(message) },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { Button(onConfirm) { Text(stringResource(R.string.confirm)) } })
}

@Composable
fun OptionCheckbox(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(checked, onChange)
        Text(label)
    }
}

@Composable
fun IntField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(value, { if (it.all { c -> c in '0'..'9' } && it.length <= 4) onChange(it) },
        modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable
fun NumberDialog(title: String, initial: Int, range: IntRange, onDismiss: () -> Unit, onApply: (Int) -> Unit) {
    var value by rememberSaveable { mutableStateOf(initial.toString()) }
    val number = value.toIntOrNull()?.takeIf { it in range }
    AlertDialog(onDismiss, title = { Text(title) }, text = { IntField(title, value, { value = it }) },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { Button({ number?.let(onApply) }, enabled = number != null) { Text(stringResource(R.string.confirm)) } })
}

@Composable
fun <T> Choices(label: String, selected: T, values: List<T>, describe: @Composable (T) -> String, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }) { Text(label + " · " + describe(selected)) }
        DropdownMenu(expanded, { expanded = false }) {
            values.forEach {
                val text = describe(it)
                DropdownMenuItem(text = { Text(text) }, onClick = { expanded = false; choose(it) })
            }
        }
    }
}

fun LocalDate.display(): String = format(DateTimeFormatter.ofPattern("M月d日（E）", Locale.JAPAN))
fun List<Int>.display(): String = joinToString(" / ")

@Composable
fun TotalsText(totals: Totals) = Text(stringResource(R.string.totals, totals.sets, totals.reps))

@Composable
fun PlanEditor(title: String, initial: List<Int>, minimum: Int = 0, max: Int = 999,
               previous: List<Int> = emptyList(), onDismiss: () -> Unit, onApply: (List<Int>) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial.joinToString(", ")) }
    var each by rememberSaveable { mutableStateOf("10") }
    var count by rememberSaveable { mutableStateOf("3") }
    val parsed = if (text.isBlank()) emptyList() else text.trim().split(Regex("[,、/\\s]+")).map { it.toIntOrNull() }
    val valid = parsed.size in minimum..max && parsed.all { it != null && it in 1..9999 }
    val reps = each.toIntOrNull()?.takeIf { it in 1..9999 }
    val sets = count.toIntOrNull()?.takeIf { it in minimum..max }
    AlertDialog(onDismiss, title = { Text(title) }, text = {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.plan_instructions))
            OutlinedTextField(text, { if (it.length <= 8000) text = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.reps_per_set)) }, minLines = 2, maxLines = 5)
            if (valid) Text(stringResource(R.string.plan_review, parsed.size, parsed.filterNotNull().display()))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({
                    text = (parsed.filterNotNull() + (parsed.lastOrNull() ?: reps ?: 10)).joinToString(", ")
                }, enabled = parsed.size < max && parsed.none { it == null }) {
                    Text(stringResource(R.string.append_plan_set))
                }
                TextButton({
                    text = parsed.dropLast(1).joinToString(", ") { it?.toString().orEmpty() }
                }, enabled = parsed.isNotEmpty()) {
                    Text(stringResource(R.string.remove_plan_last))
                }
            }
            if (previous.isNotEmpty()) SecondaryAction(stringResource(R.string.enter_previous), previous.size <= max) { text = previous.joinToString(", ") }
            SecondaryAction(stringResource(R.string.reset_candidates)) { text = initial.joinToString(", ") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IntField(stringResource(R.string.reps), each, { each = it }, Modifier.weight(1f))
                IntField(stringResource(R.string.set_count), count, { count = it }, Modifier.weight(1f))
            }
            SecondaryAction(stringResource(R.string.fill_uniform), reps != null && sets != null) {
                text = List(requireNotNull(sets)) { requireNotNull(reps) }.joinToString(", ")
            }
        }
    }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { Button({ onApply(parsed.filterNotNull()) }, enabled = valid) { Text(stringResource(R.string.confirm)) } })
}
