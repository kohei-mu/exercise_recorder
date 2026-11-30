package com.traininglog

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.withTransaction
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.preferences by preferencesDataStore("training_settings")

class SettingsStore(context: Context) {
    private val store = context.applicationContext.preferences
    private val theme = stringPreferencesKey("theme")
    private val sunday = booleanPreferencesKey("sunday")
    private val goal = intPreferencesKey("weekly_goal")
    private val metric = stringPreferencesKey("metric")
    private val reps = intPreferencesKey("reps")
    private val sets = intPreferencesKey("sets")
    private val haptics = booleanPreferencesKey("haptics")
    private val animations = booleanPreferencesKey("animations")

    val values = store.data.map {
        Settings(
            Theme.entries.find { value -> value.name == it[theme] } ?: Theme.SYSTEM,
            it[sunday] ?: false,
            it[goal]?.takeIf { value -> value in 0..7 } ?: 3,
            Metric.entries.find { value -> value.name == it[metric] } ?: Metric.SETS,
            it[reps]?.takeIf { value -> value in 1..9999 } ?: 10,
            it[sets]?.takeIf { value -> value in 1..999 } ?: 3,
            it[haptics] ?: true, it[animations] ?: true
        )
    }
    suspend fun write(value: Settings) {
        require(value.valid())
        store.edit {
            it[theme] = value.theme.name
            it[sunday] = value.sunday
            it[goal] = value.weeklyGoal
            it[metric] = value.metric.name
            it[reps] = value.reps
            it[sets] = value.sets
            it[haptics] = value.haptics
            it[animations] = value.animations
        }
    }
}

class DuplicateExercise(val archived: Boolean) : IllegalArgumentException()
data class CopyResult(val added: Int, val replaced: Int, val skipped: Int, val excluded: Int)
data class Completion(val saved: Boolean, val goal: Boolean = false, val earned: List<String> = emptyList())

class TrainingRepository(
    private val db: TrainingDatabase,
    internal val settings: SettingsStore,
    internal val writeLock: Mutex = Mutex(),
    private val clock: Clock = Clock.systemUTC(),
    private val zone: () -> ZoneId = { ZoneId.systemDefault() }
) {
    internal val dao = db.dao()
    private var historyRevision = 0L

    val history = flow {
        var previous: History? = null
        var revision = -1L
        db.invalidationTracker.createFlow(
            "Exercise", "WorkoutDay", "WorkoutExercise", "WorkoutSet", "RecordDraft", "Template", "TemplateExercise"
        ).collect { tables ->
            val next = writeLock.withLock {
                val cached = previous
                if (cached != null && tables == setOf("RecordDraft") && revision == historyRevision) {
                    cached.withDrafts(dao.drafts())
                } else {
                    History(dao.snapshot()).also { revision = historyRevision }
                }
            }
            previous = next
            emit(next)
        }
    }

    // Call with writeLock held so draft-only reads cannot use an outdated history index.
    internal suspend fun <T> writeRecordsLocked(block: suspend () -> T): T {
        historyRevision++
        return db.withTransaction { block() }
    }
    private fun now() = clock.millis()
    fun today(): LocalDate = clock.instant().atZone(zone()).toLocalDate()
    private fun checkDate(date: LocalDate) = require(date <= today() && date.year in 1..9999)
    private suspend fun <T> write(draftsOnly: Boolean = false, block: suspend () -> T): T =
        writeLock.withLock {
            if (draftsOnly) db.withTransaction { block() } else writeRecordsLocked(block)
        }

    suspend fun saveExercise(existing: String?, name: String, category: String, note: String,
                             reps: Int?, sets: Int?): String = write {
        saveExerciseRow(existing, name, category, note, reps, sets)
    }

    suspend fun createAndAdd(date: LocalDate, name: String, category: String, note: String,
                             reps: Int?, sets: Int?, defaults: Settings): String = write {
        val exercise = saveExerciseRow(null, name, category, note, reps, sets)
        addExerciseToDay(date, exercise, defaults)
    }

    private suspend fun saveExerciseRow(existing: String?, name: String, category: String, note: String,
                                        reps: Int?, sets: Int?): String {
        val trimmed = name.trim()
        val key = normalized(trimmed)
        require(trimmed.length in 1..80 && category.trim().length <= 40 && note.trim().length <= 1000)
        require(reps == null || reps in 1..9999)
        require(sets == null || sets in 1..999)
        dao.byName(key)?.takeIf { it.id != existing }?.let { throw DuplicateExercise(it.archived) }
        val old = existing?.let { requireNotNull(dao.exercise(it)) }
        val value = Exercise(old?.id ?: id(), trimmed, key, category.trim().ifEmpty { null },
            note.trim().ifEmpty { null }, reps, sets, old?.archived ?: false, old?.createdAt ?: now(), now())
        dao.put(value)
        return value.id
    }

    suspend fun archive(exercise: String, archived: Boolean) = write {
        val old = requireNotNull(dao.exercise(exercise))
        dao.put(old.copy(archived = archived, updatedAt = now()))
    }

    private suspend fun addCard(day: WorkoutDay, exercise: String, plan: List<Int>, position: Int): String {
        require(position in 0 until Int.MAX_VALUE)
        val card = WorkoutExercise(id(), day.id, exercise, position, plan, false, now(), now())
        dao.put(card)
        dao.put(newDraft(card, Mode.PRESET, emptyList()))
        return card.id
    }

    private suspend fun getDay(date: LocalDate): WorkoutDay =
        dao.day(date.toString()) ?: WorkoutDay(id(), date.toString(), null, now(), now()).also { dao.put(it) }

    suspend fun add(date: LocalDate, exercise: String, defaults: Settings): String = write {
        addExerciseToDay(date, exercise, defaults)
    }

    private suspend fun addExerciseToDay(date: LocalDate, exercise: String, defaults: Settings): String {
        checkDate(date)
        val day = getDay(date)
        val cards = dao.dayCards(day.id)
        cards.find { it.exerciseId == exercise }?.let { return it.id }
        val value = requireNotNull(dao.exercise(exercise))
        require(!value.archived)
        val plan = dao.previous(exercise, date.toString()).map { it.reps }.ifEmpty {
            List(value.defaultSetCount ?: defaults.sets) { value.defaultReps ?: defaults.reps }
        }
        return addCard(day, exercise, plan, (cards.maxOfOrNull { it.position } ?: -1) + 1)
    }

    private fun newDraft(card: WorkoutExercise, mode: Mode, sets: List<WorkoutSet>) =
        RecordDraft(id(), card.id,
            if (mode == Mode.COUNTER) 0 else card.plannedReps.getOrNull(sets.size) ?: sets.lastOrNull()?.reps ?: 0,
            mode, false, now())

    private suspend fun remakeDraft(card: WorkoutExercise, old: RecordDraft, sets: List<WorkoutSet>, mode: Mode = old.mode) {
        dao.deleteDraft(card.id)
        dao.put(newDraft(card, mode, sets))
    }

    suspend fun counter(cardId: String, draftId: String, value: Int, delta: Boolean) = write(draftsOnly = true) {
        val current = dao.draft(cardId)?.takeIf { it.id == draftId } ?: return@write
        val next = if (delta) (current.currentReps + value).coerceIn(0, 9999) else value
        require(next in 0..9999)
        dao.put(current.copy(currentReps = next, manuallyEdited = true, updatedAt = now()))
    }

    suspend fun resetDraft(cardId: String, draftId: String) = write(draftsOnly = true) {
        val current = dao.draft(cardId)?.takeIf { it.id == draftId } ?: return@write
        val card = requireNotNull(dao.card(cardId))
        dao.put(newDraft(card, current.mode, dao.cardSets(cardId)).copy(id = current.id))
    }

    suspend fun switchMode(cardId: String, draftId: String, confirmed: Boolean) = write(draftsOnly = true) {
        val current = dao.draft(cardId)?.takeIf { it.id == draftId } ?: return@write
        require(confirmed || !current.manuallyEdited)
        val card = requireNotNull(dao.card(cardId))
        remakeDraft(card, current, dao.cardSets(cardId), if (current.mode == Mode.PRESET) Mode.COUNTER else Mode.PRESET)
    }

    suspend fun plan(cardId: String, values: List<Int>, remainingOnly: Boolean = false, discard: Boolean = false): Boolean = write {
        requirePlan(values)
        val card = requireNotNull(dao.card(cardId))
        checkDate(LocalDate.parse(dao.date(card.workoutDayId)))
        val draft = dao.draft(cardId)
        if (remainingOnly && !discard && draft?.manuallyEdited == true) return@write false
        val sets = dao.cardSets(cardId)
        val result = if (remainingOnly) replaceRemaining(card.plannedReps, sets.map { it.reps }, values) else values
        val updated = card.copy(plannedReps = result, updatedAt = now())
        dao.put(updated)
        if (draft != null && (!draft.manuallyEdited || discard)) remakeDraft(updated, draft, sets)
        true
    }

    suspend fun complete(cardId: String, draftId: String, bulk: List<Int>? = null,
                         discard: Boolean = false, expectedCount: Int? = null): Completion = write {
        val draft = dao.draft(cardId)?.takeIf { it.id == draftId } ?: return@write Completion(false)
        val card = requireNotNull(dao.card(cardId))
        val date = LocalDate.parse(dao.date(card.workoutDayId))
        checkDate(date)
        val actual = dao.cardSets(cardId)
        require(expectedCount == null || expectedCount == actual.size)
        require(bulk == null || discard || !draft.manuallyEdited)
        val values = bulk ?: listOf(draft.currentReps)
        requirePlan(values)
        require(values.isNotEmpty() && actual.size + values.size <= 999)
        val counts = dao.activityCounts(today().toString())
        val days = counts.map { LocalDate.parse(it.date) }
        val total = counts.sumOf { it.sets }
        val before = badges(days, total).filter { it.earned }.map { it.key }.toSet()
        val lastPosition = actual.lastOrNull()?.position ?: -1L
        require(lastPosition < Long.MAX_VALUE - values.size)
        val start = lastPosition + 1
        val added = values.mapIndexed { index, reps ->
            WorkoutSet(id(), cardId, start + index, reps, now(), draft.id.takeIf { index == 0 }, now())
        }
        dao.insertSets(added)
        val reached = !card.goalCelebrated && card.plannedReps.isNotEmpty() &&
            actual.size < card.plannedReps.size && actual.size + added.size >= card.plannedReps.size
        if (reached) dao.put(card.copy(goalCelebrated = true, updatedAt = now()))
        remakeDraft(card, draft, actual + added)
        val afterDays = if (date in days) days else days + date
        val earned = badges(afterDays, total + added.size).filter { it.earned && it.key !in before }.map { it.key }
        Completion(true, reached, earned)
    }

    suspend fun editSet(setId: String, reps: Int?) = write {
        val set = dao.set(setId) ?: return@write
        if (reps == null) dao.deleteSet(setId) else {
            require(reps in 1..9999)
            dao.update(set.copy(reps = reps, updatedAt = now()))
        }
        val card = requireNotNull(dao.card(set.workoutExerciseId))
        dao.draft(card.id)?.takeUnless { it.manuallyEdited }?.let { remakeDraft(card, it, dao.cardSets(card.id)) }
    }

    suspend fun deleteDay(date: LocalDate) = write { dao.deleteDay(date.toString()) }
    suspend fun deleteCard(cardId: String) = write { dao.deleteCard(cardId) }

    suspend fun copy(date: LocalDate, source: Map<String, List<Int>>, replace: Boolean,
                     discard: Boolean, restoreArchived: Boolean): CopyResult = write {
        checkDate(date)
        source.values.forEach(::requirePlan)
        var day = dao.day(date.toString())
        val existing = day?.let { dao.dayCards(it.id) }.orEmpty().associateBy { it.exerciseId }
        var position = (existing.values.maxOfOrNull { it.position } ?: -1) + 1
        var added = 0
        var replaced = 0
        var skipped = 0
        var excluded = 0
        for ((exerciseId, plan) in source) {
            val old = existing[exerciseId]
            val exercise = requireNotNull(dao.exercise(exerciseId))
            if (old != null && !replace) {
                skipped++
                continue
            }
            if (exercise.archived && old == null) {
                if (!restoreArchived) {
                    excluded++
                    continue
                }
                dao.put(exercise.copy(archived = false, updatedAt = now()))
            }
            if (old == null) {
                val target = day ?: getDay(date).also { day = it }
                addCard(target, exerciseId, plan, position++)
                added++
            } else {
                val actual = dao.cardSets(old.id)
                val draft = requireNotNull(dao.draft(old.id))
                require(discard || !draft.manuallyEdited)
                val updated = old.copy(plannedReps = replaceRemaining(old.plannedReps, actual.map { it.reps }, plan),
                    updatedAt = now())
                dao.put(updated)
                remakeDraft(updated, draft, actual)
                replaced++
            }
        }
        CopyResult(added, replaced, skipped, excluded)
    }

    suspend fun saveTemplate(templateId: String?, name: String, source: Map<String, List<Int>>) = write {
        val trimmed = name.trim()
        require(trimmed.length in 1..80 && source.isNotEmpty())
        source.values.forEach(::requirePlan)
        val old = templateId?.let { requireNotNull(dao.template(it)) }
        val template = Template(old?.id ?: id(), trimmed, old?.createdAt ?: now(), now())
        dao.put(template)
        dao.deleteTemplateCards(template.id)
        dao.insertTemplateCards(source.entries.mapIndexed { index, (exercise, plan) ->
            TemplateExercise(id(), template.id, exercise, index, plan)
        })
    }

    suspend fun deleteTemplate(templateId: String) = write { dao.deleteTemplate(templateId) }
    suspend fun saveSettings(value: Settings) = writeLock.withLock { settings.write(value) }
}
