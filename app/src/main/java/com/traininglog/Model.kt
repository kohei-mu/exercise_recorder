package com.traininglog

import androidx.room.*
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.Serializable

internal fun id() = UUID.randomUUID().toString()
internal fun normalized(name: String) = name.trim().lowercase(Locale.ROOT)
internal fun requirePlan(reps: List<Int>) {
    require(reps.size <= 999 && reps.all { it in 1..9999 })
}

@Serializable
@Entity(indices = [Index("normalizedName", unique = true)])
data class Exercise(
    @PrimaryKey val id: String, val name: String, val normalizedName: String,
    val category: String?, val note: String?, val defaultReps: Int?, val defaultSetCount: Int?,
    val archived: Boolean, val createdAt: Long, val updatedAt: Long
)

@Serializable
@Entity(indices = [Index("date", unique = true)])
data class WorkoutDay(
    @PrimaryKey val id: String, val date: String, val note: String?,
    val createdAt: Long, val updatedAt: Long
)

@Serializable
@Entity(
    foreignKeys = [
        ForeignKey(entity = WorkoutDay::class, parentColumns = ["id"], childColumns = ["workoutDayId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Exercise::class, parentColumns = ["id"], childColumns = ["exerciseId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index("workoutDayId", "exerciseId", unique = true), Index("exerciseId")]
)
data class WorkoutExercise(
    @PrimaryKey val id: String, val workoutDayId: String, val exerciseId: String,
    val position: Int, val plannedReps: List<Int>, val goalCelebrated: Boolean,
    val createdAt: Long, val updatedAt: Long
)

@Serializable
@Entity(
    foreignKeys = [ForeignKey(entity = WorkoutExercise::class, parentColumns = ["id"], childColumns = ["workoutExerciseId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("workoutExerciseId", "position", unique = true), Index("sourceDraftId", unique = true)]
)
data class WorkoutSet(
    @PrimaryKey val id: String, val workoutExerciseId: String, val position: Long,
    val reps: Int, val completedAt: Long, val sourceDraftId: String?, val updatedAt: Long
)

@Serializable
enum class Mode { PRESET, COUNTER }

@Serializable
@Entity(
    foreignKeys = [ForeignKey(entity = WorkoutExercise::class, parentColumns = ["id"], childColumns = ["workoutExerciseId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("workoutExerciseId", unique = true)]
)
data class RecordDraft(
    @PrimaryKey val id: String, val workoutExerciseId: String, val currentReps: Int,
    val mode: Mode, val manuallyEdited: Boolean, val updatedAt: Long
)

@Serializable
@Entity
data class Template(@PrimaryKey val id: String, val name: String, val createdAt: Long, val updatedAt: Long)

@Serializable
@Entity(
    foreignKeys = [
        ForeignKey(entity = Template::class, parentColumns = ["id"], childColumns = ["templateId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Exercise::class, parentColumns = ["id"], childColumns = ["exerciseId"], onDelete = ForeignKey.RESTRICT)
    ],
    indices = [Index("templateId", "exerciseId", unique = true), Index("exerciseId")]
)
data class TemplateExercise(
    @PrimaryKey val id: String, val templateId: String, val exerciseId: String,
    val position: Int, val plannedReps: List<Int>
)

@Serializable
data class Records(
    val exercises: List<Exercise>, val workoutDays: List<WorkoutDay>,
    val workoutExercises: List<WorkoutExercise>, val workoutSets: List<WorkoutSet>,
    val recordDrafts: List<RecordDraft>, val templates: List<Template>,
    val templateExercises: List<TemplateExercise>
) {
    companion object {
        val Empty = Records(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    }
}

@Serializable
enum class Theme { SYSTEM, LIGHT, DARK }
@Serializable
enum class Metric { SETS, REPS, EXERCISES }

@Serializable
data class Settings(
    val theme: Theme = Theme.SYSTEM, val sunday: Boolean = false, val weeklyGoal: Int = 3,
    val metric: Metric = Metric.SETS, val reps: Int = 10, val sets: Int = 3,
    val haptics: Boolean = true, val animations: Boolean = true
) {
    fun valid() = weeklyGoal in 0..7 && reps in 1..9999 && sets in 1..999
}

data class Totals(val sets: Long = 0, val reps: Long = 0, val exercises: Long = 0) {
    fun value(metric: Metric) = when (metric) {
        Metric.SETS -> sets
        Metric.REPS -> reps
        Metric.EXERCISES -> exercises
    }
}

data class CardRecord(val card: WorkoutExercise, val exercise: Exercise, val date: LocalDate,
                      val sets: List<WorkoutSet>) {
    val reps = sets.sumOf { it.reps.toLong() }
    val actual = sets.map { it.reps }
}

class History private constructor(val records: Records, private val index: Index) {
    constructor(records: Records) : this(records, Index(records))

    val exercises = index.exercises
    val cards = index.cards
    val byDate = index.byDate
    val byExercise = index.byExercise
    val activity = index.activity
    val activeDays = index.activeDays
    val drafts = records.recordDrafts.associateBy { it.workoutExerciseId }

    internal fun withDrafts(drafts: List<RecordDraft>): History =
        History(records.copy(recordDrafts = drafts), index)

    private class Index(records: Records) {
        val exercises = records.exercises.associateBy { it.id }
        private val dates = records.workoutDays.associate { it.id to LocalDate.parse(it.date) }
        private val sets = records.workoutSets.groupBy { it.workoutExerciseId }
        val cards = records.workoutExercises.map {
            CardRecord(it, exercises.getValue(it.exerciseId), dates.getValue(it.workoutDayId),
                sets[it.id].orEmpty().sortedBy(WorkoutSet::position))
        }.sortedWith(compareBy({ it.card.position }, { it.card.id }))
        val byDate = cards.groupBy { it.date }
        val byExercise = cards.groupBy { it.exercise.id }
        val activity = byDate.mapValues { (_, rows) -> totals(rows) }.filterValues { it.sets > 0 }
        val activeDays = activity.keys.sorted()
    }

    fun previous(exercise: String, before: LocalDate) =
        byExercise[exercise].orEmpty().filter { it.date < before && it.sets.isNotEmpty() }.maxByOrNull { it.date }
    fun menu(date: LocalDate) = byDate[date].orEmpty().filter { it.sets.isNotEmpty() }
        .associate { it.exercise.id to it.actual }

    companion object {
        fun totals(cards: List<CardRecord>) = Totals(cards.sumOf { it.sets.size.toLong() },
            cards.sumOf { it.reps }, cards.count { it.sets.isNotEmpty() }.toLong())
    }
}

fun weekStart(date: LocalDate, sunday: Boolean): LocalDate =
    date.with(TemporalAdjusters.previousOrSame(if (sunday) DayOfWeek.SUNDAY else DayOfWeek.MONDAY))

enum class Period { WEEK, MONTH, DAYS30, YEAR, ALL }
fun Period.start(today: LocalDate, sunday: Boolean): LocalDate = when (this) {
    Period.WEEK -> weekStart(today, sunday)
    Period.MONTH -> today.withDayOfMonth(1)
    Period.DAYS30 -> today.minusDays(29)
    Period.YEAR -> today.withDayOfYear(1)
    Period.ALL -> LocalDate.MIN
}

fun intensity(value: Long, metric: Metric): Int {
    val thresholds = when (metric) {
        Metric.SETS -> listOf(1, 4, 7, 10)
        Metric.REPS -> listOf(1, 31, 61, 101)
        Metric.EXERCISES -> listOf(1, 2, 3, 4)
    }
    return thresholds.count { value >= it }
}

fun currentStreak(days: Set<LocalDate>, today: LocalDate): Int {
    var day = if (today in days) today else today.minusDays(1)
    var count = 0
    while (day in days) {
        count++
        day = day.minusDays(1)
    }
    return count
}

fun longestStreak(days: List<LocalDate>): Int {
    var previous: LocalDate? = null
    var run = 0
    var longest = 0
    for (date in days.distinct().sorted()) {
        run = if (previous?.plusDays(1) == date) run + 1 else 1
        longest = maxOf(longest, run)
        previous = date
    }
    return longest
}

data class Badge(val key: String, val value: Long, val target: Long) {
    val earned get() = value >= target
}

fun badges(history: History, today: LocalDate): List<Badge> {
    val days = history.activeDays.filter { it <= today }
    return badges(days, days.sumOf { history.activity.getValue(it).sets })
}

internal fun badges(days: List<LocalDate>, sets: Long): List<Badge> {
    return listOf(1, 7, 30, 100).map {
        Badge(if (it == 1) "first_day" else "days_$it", days.size.toLong(), it.toLong())
    } + listOf(100, 500, 1000).map {
        Badge("sets_$it", sets, it.toLong())
    } + Badge("streak_7", longestStreak(days).toLong(), 7)
}

fun replaceRemaining(existing: List<Int>, actual: List<Int>, source: List<Int>) =
    actual.mapIndexed { index, reps -> existing.getOrElse(index) { reps } } + source.drop(actual.size)
