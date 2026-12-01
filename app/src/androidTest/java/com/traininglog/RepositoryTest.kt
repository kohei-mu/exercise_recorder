package com.traininglog

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val date = LocalDate.parse("2024-03-02")
    private val clock = Clock.fixed(Instant.parse("2024-03-02T00:30:00Z"), ZoneId.of("UTC"))
    private lateinit var db: TrainingDatabase
    private lateinit var repo: TrainingRepository
    private lateinit var store: SettingsStore
    private lateinit var backup: BackupManager
    private var zone = ZoneId.of("UTC")

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, TrainingDatabase::class.java).build()
        store = SettingsStore(context)
        repo = TrainingRepository(db, store, clock = clock, zone = { zone })
        backup = BackupManager(context, repo)
        runBlocking { store.write(Settings()) }
    }

    @After fun close() { db.close() }

    private suspend fun create(name: String = "Squat") = repo.saveExercise(null, name, "", "", null, null)
    private suspend fun history() = History(db.dao().snapshot())
    private suspend fun row(card: String) = history().cards.single { it.card.id == card }
    private suspend fun draft(card: String) = requireNotNull(db.dao().draft(card))
    private suspend fun complete(card: String, values: List<Int>? = null) =
        repo.complete(card, draft(card).id, values)

    @Test fun plannedSetsAndPreviousAreSeparateT02T03T04T09T12() = runBlocking {
        val exercise = create()
        val duplicate = runCatching { create(" squat ") }.exceptionOrNull()
        assertTrue(duplicate is DuplicateExercise)
        val start = date.minusDays(1)
        val card = repo.add(start, exercise, Settings())
        assertEquals(listOf(10, 10, 10), row(card).card.plannedReps)
        assertTrue(history().activity.isEmpty())
        repo.plan(card, listOf(15, 15, 10))
        repeat(3) { assertTrue(complete(card)) }
        assertEquals(40L, row(card).reps)
        assertEquals(1, intensity(history().activity.getValue(start).sets, Metric.SETS))
        val today = repo.add(date, exercise, Settings())
        assertEquals(listOf(15, 15, 10), row(today).card.plannedReps)
        assertFalse(date in history().activity)
        assertTrue(complete(card))
        assertEquals(4, row(card).sets.size)
        assertEquals(3, row(card).card.plannedReps.size)
    }

    @Test fun counterValidationOrderingAndDeduplicationT05T06T07T30() = runBlocking {
        val card = repo.add(date, create(), Settings())
        repo.switchMode(card, draft(card).id, false)
        val token = draft(card).id
        assertTrue(runCatching { repo.complete(card, token) }.isFailure)
        assertTrue(row(card).sets.isEmpty())
        repeat(12) { repo.counter(card, token, 1, true) }
        repo.counter(card, token, -1, true)
        assertTrue(runCatching { repo.switchMode(card, token, false) }.isFailure)
        assertEquals(11, draft(card).currentReps)
        val one = async { repo.complete(card, token) }
        val two = async { repo.complete(card, token) }
        assertEquals(1, listOf(one.await(), two.await()).count { saved -> saved })
        assertEquals(listOf(11), row(card).actual)
        assertEquals(0, draft(card).currentReps)
        assertEquals(Mode.COUNTER, draft(card).mode)
    }

    @Test fun bulkRollbackEditingAndAchievementRecalculationT10T11T13T14T27() = runBlocking {
        val card = repo.add(date, create(), Settings())
        repo.plan(card, listOf(15, 15, 10))
        assertTrue(runCatching { complete(card, listOf(15, 0, 10)) }.isFailure)
        assertTrue(row(card).actual.isEmpty())
        assertTrue(complete(card))
        assertTrue(badges(history(), date).first().earned)
        assertEquals(listOf(15, 10), row(card).card.plannedReps.drop(row(card).sets.size))
        assertTrue(complete(card, listOf(15, 10)))
        assertEquals(40L, row(card).reps)
        val ordered = row(card).sets
        repo.editSet(ordered[1].id, null)
        repo.editSet(ordered[0].id, 12)
        assertEquals(listOf(12, 10), row(card).actual)
        assertEquals(22L, history().activity.getValue(date).reps)
        row(card).sets.forEach { repo.editSet(it.id, null) }
        assertTrue(history().activity.isEmpty())
        assertFalse(badges(history(), date).first().earned)
        assertTrue(complete(card, listOf(12, 11, 10)))
        assertTrue(badges(history(), date).first().earned)
    }

    @Test fun uniqueDaysWeeksTimeZonesAndFutureT16T18T26T29() = runBlocking {
        val exercise = create()
        val other = create("Push up")
        for (day in 0L..2L) complete(repo.add(date.minusDays(day), exercise, Settings()))
        complete(repo.add(date, other, Settings()))
        assertEquals(3, history().activeDays.count { it in weekStart(date, false)..date })
        assertEquals(Totals(2, 20, 2), history().activity[date])
        assertTrue(runCatching { repo.add(date.plusDays(1), exercise, Settings()) }.isFailure)
        assertTrue(runCatching { repo.copy(date.plusDays(1), mapOf(exercise to listOf(10)), false, false, false) }.isFailure)
        zone = ZoneId.of("America/Los_Angeles")
        assertEquals(date.minusDays(1), repo.today())
        assertTrue(date in history().activity)
    }

    @Test fun archiveTemplateCopyAndCascadeT19T20T21() = runBlocking {
        val exercise = create()
        val past = date.minusDays(1)
        val previous = repo.add(past, exercise, Settings())
        complete(previous, listOf(15, 15, 10))
        repo.saveTemplate(null, "Legs", history().menu(past))
        val template = history().records.templates.single().id
        val source = templateMenu(history(), template)
        repo.saveExercise(exercise, "Leg exercise", "", "", null, null)
        repo.archive(exercise, true)
        assertEquals("Leg exercise", row(previous).exercise.name)
        assertEquals(1, repo.copy(date, source, false, false, false).excluded)
        assertEquals(1, repo.copy(date, source, false, false, true).added)
        assertFalse(history().exercises.getValue(exercise).archived)
        val today = history().byDate.getValue(date).single().card.id
        repo.saveTemplate(template, "Legs", mapOf(exercise to listOf(20, 30)))
        assertEquals(listOf(15, 15, 10), row(today).card.plannedReps)
        assertEquals(1, repo.copy(date, source, false, false, false).skipped)
        complete(today)
        assertEquals(1, repo.copy(date, templateMenu(history(), template), true, false, false).replaced)
        assertEquals(listOf(15, 30), row(today).card.plannedReps)
        assertEquals(listOf(15), row(today).actual)
        assertTrue(runCatching { db.dao().clearExercises() }.isFailure)
        repo.deleteDay(date)
        assertTrue(date !in history().byDate)
        assertNull(db.dao().draft(today))
        assertTrue(db.dao().cardSets(today).isEmpty())
    }

    @Test fun restoresAllDataAndRecoversOnEitherSideOfCommitT22T23T24() = runBlocking {
        val exercise = create()
        val card = repo.add(date, exercise, Settings())
        complete(card)
        val old = history().records
        repo.switchMode(card, draft(card).id, false)
        repo.counter(card, draft(card).id, 7, false)
        repo.saveTemplate(null, "Daily", history().menu(date))
        val replacement = Backup(1, clock.instant().toString(), "1.0", history().records, Settings(weeklyGoal = 5))
        val original = replacement.copy(data = old, settings = Settings())
        backup.restore(original)
        val decoded = BackupCodec.decode(BackupCodec.encode(replacement))
        assertTrue(runCatching { backup.restore(decoded.copy(schemaVersion = 2)) }.isFailure)
        assertEquals(old, history().records)
        assertTrue(runCatching { backup.restore(decoded, afterJournal = { error("interrupted") }) }.isFailure)
        backup.recover()
        assertEquals(old, history().records)
        assertEquals(3, store.values.first().weeklyGoal)
        assertTrue(runCatching { backup.restore(decoded, afterCommit = { error("interrupted") }) }.isFailure)
        backup.recover()
        assertEquals(decoded.data, history().records)
        assertEquals(decoded.settings, store.values.first())
        assertEquals(7, draft(card).currentReps)
    }

    @Test fun reusingPreviousPlanRequiresConsentForTheLatestDraft() = runBlocking {
        val card = repo.add(date, create(), Settings())
        val displayed = draft(card)
        assertFalse(displayed.manuallyEdited)
        repo.counter(card, displayed.id, 1, true)

        val edited = draft(card)
        val existing = row(card).card.plannedReps
        val previous = listOf(12, 8)
        assertFalse(repo.plan(card, previous, remainingOnly = true))
        assertEquals(edited, draft(card))
        assertEquals(existing, row(card).card.plannedReps)

        assertTrue(repo.plan(card, previous, remainingOnly = true, discard = true))
        assertEquals(previous, row(card).card.plannedReps)
        assertEquals(12, draft(card).currentReps)
        assertFalse(draft(card).manuallyEdited)
    }

    @Test fun creatingExerciseAndAddingItToTheDayIsAtomic() = runBlocking {
        zone = ZoneId.of("America/Los_Angeles")
        val failure = runCatching {
            repo.createAndAdd(date, "Squat", "", "", null, null, Settings())
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals(Records.Empty, db.dao().snapshot())

        val card = repo.createAndAdd(repo.today(), "Squat", "", "", null, null, Settings())
        assertEquals("Squat", row(card).exercise.name)
        assertEquals(listOf(10, 10, 10), row(card).card.plannedReps)
        assertEquals(10, draft(card).currentReps)
    }

    @Test fun restoringLargePositionsPreservesOrderAndAllowsNewRecords() = runBlocking {
        val card = repo.add(date, create(), Settings())
        assertTrue(complete(card, listOf(7, 12)))
        val snapshot = db.dao().snapshot()
        val sets = db.dao().cardSets(card)
        val imported = snapshot.copy(
            workoutExercises = listOf(snapshot.workoutExercises.single().copy(position = Int.MAX_VALUE)),
            workoutSets = listOf(sets[1].copy(position = Long.MAX_VALUE), sets[0].copy(position = Long.MAX_VALUE - 1))
        )
        val file = Backup(1, clock.instant().toString(), "1.0", imported, Settings())
        backup.restore(BackupCodec.decode(BackupCodec.encode(file)))

        val another = repo.add(date, create("Push-up"), Settings())
        assertEquals(1, row(another).card.position)
        repeat(2) { assertTrue(complete(card)) }
        assertEquals(listOf(7, 12, 10, 10), row(card).actual)
        assertEquals(listOf(0L, 1L, 2L, 3L), row(card).sets.map { it.position })
        val exported = file.copy(data = db.dao().snapshot())
        assertEquals(exported, BackupCodec.decode(BackupCodec.encode(exported)))
    }

    @Test fun draftUpdatesReuseTheHistoryIndexAndSetCompletionRefreshesIt() = runBlocking {
        val card = repo.add(date, create(), Settings())
        val snapshots = Channel<History>(Channel.UNLIMITED)
        val collection = launch { repo.history.collect { snapshots.send(it) } }
        suspend fun nextMatching(predicate: (History) -> Boolean): History = withTimeout(5000) {
            var snapshot = snapshots.receive()
            while (!predicate(snapshot)) snapshot = snapshots.receive()
            snapshot
        }
        try {
            val initial = nextMatching { it.drafts[card]?.currentReps == 10 }
            val draft = initial.drafts.getValue(card)
            repo.counter(card, draft.id, 1, true)
            val edited = nextMatching { it.drafts[card]?.currentReps == 11 }
            assertSame(initial.cards, edited.cards)
            assertSame(initial.activity, edited.activity)

            assertTrue(repo.complete(card, draft.id))
            val completed = nextMatching { it.activity[date]?.sets == 1L }
            assertNotSame(edited.cards, completed.cards)
            assertEquals(11L, completed.activity.getValue(date).reps)
            assertNotEquals(draft.id, completed.drafts.getValue(card).id)
        } finally {
            collection.cancelAndJoin()
            snapshots.close()
        }
    }

    @Test fun persistentDatabaseReopensWithDraftT02T08() = runBlocking {
        val name = "test-" + id()
        val first = Room.databaseBuilder(context, TrainingDatabase::class.java, name).build()
        try {
            val writer = TrainingRepository(first, store, clock = clock, zone = { zone })
            val exercise = writer.saveExercise(null, "Squat", "", "", null, null)
            val card = writer.add(date, exercise, Settings())
            writer.switchMode(card, requireNotNull(first.dao().draft(card)).id, false)
            writer.counter(card, requireNotNull(first.dao().draft(card)).id, 7, false)
            first.close()
            val reopened = Room.databaseBuilder(context, TrainingDatabase::class.java, name).build()
            try {
                assertEquals(exercise, reopened.dao().exercises().single().id)
                val draft = requireNotNull(reopened.dao().draft(card))
                assertEquals(Mode.COUNTER, draft.mode)
                assertEquals(7, draft.currentReps)
                assertTrue(reopened.dao().sets().isEmpty())
            } finally {
                reopened.close()
            }
        } finally {
            first.close()
            context.deleteDatabase(name)
        }
        Unit
    }
}
