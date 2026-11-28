package com.traininglog

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class RulesTest {
    @Test fun heatMapBoundariesT15() {
        val boundaries = mapOf(
            Metric.SETS to listOf(0L, 1, 3, 4, 6, 7, 9, 10),
            Metric.REPS to listOf(0L, 1, 30, 31, 60, 61, 100, 101),
            Metric.EXERCISES to listOf(0L, 1, 1, 2, 2, 3, 3, 4)
        )
        boundaries.forEach { (metric, values) ->
            assertEquals(listOf(0, 1, 1, 2, 2, 3, 3, 4), values.map { intensity(it, metric) })
        }
    }

    @Test fun datesAcrossWeeksYearsAndLeapDayT17() {
        val newYear = LocalDate.parse("2024-01-01")
        assertEquals(newYear, weekStart(newYear, false))
        assertEquals(LocalDate.parse("2023-12-31"), weekStart(newYear, true))
        val leap = LocalDate.parse("2024-02-29")
        assertEquals(LocalDate.parse("2024-01-31"), Period.DAYS30.start(leap, false))
        assertEquals(LocalDate.parse("2024-02-01"), Period.MONTH.start(leap, false))
        assertEquals(newYear, Period.YEAR.start(leap, false))
    }

    @Test fun replacementPreservesCompletedSlotsT21() {
        assertEquals(listOf(15, 8, 30), replaceRemaining(listOf(15), listOf(10, 8), listOf(10, 20, 30)))
        assertEquals(listOf(15, 8), replaceRemaining(listOf(15), listOf(10, 8), listOf(10)))
        assertEquals(listOf(5, 6), replaceRemaining(listOf(15), emptyList(), listOf(5, 6)))
    }

    @Test fun streakRemainsThroughTodayAndExpiresTomorrowT28() {
        val today = LocalDate.parse("2024-03-02")
        val days = (1L..3L).map { today.minusDays(it) }
        assertEquals(3, currentStreak(days.toSet(), today))
        assertEquals(0, currentStreak(days.toSet(), today.plusDays(1)))
        assertEquals(3, longestStreak(days + today.plusDays(2)))
    }

    @Test fun backupValidatesTypesReferencesAndSettingsT23() {
        val backup = Backup(1, "2024-02-29T00:00:00Z", "1.0", Records.Empty, Settings())
        val text = BackupCodec.encode(backup)
        assertEquals(backup, BackupCodec.decode(text))
        val invalid = listOf("not json", text.replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
            text.replace("\"weeklyGoal\":3", "\"weeklyGoal\":9"),
            text.replace("\"reps\":10,", ""))
        invalid.forEach { assertTrue(runCatching { BackupCodec.decode(it) }.isFailure) }
        val bad = WorkoutExercise(id(), id(), id(), 0, listOf(10), false, 0, 0)
        val invalidReference = backup.copy(data = Records.Empty.copy(workoutExercises = listOf(bad)))
        assertTrue(runCatching { BackupCodec.decode(BackupCodec.encode(invalidReference)) }.isFailure)
    }

    @Test fun validatesRangeAndNormalizedNames() {
        assertEquals("push up", normalized(" Push UP "))
        requirePlan(List(999) { 9999 })
        assertTrue(runCatching { requirePlan(List(1000) { 1 }) }.isFailure)
        assertTrue(runCatching { requirePlan(listOf(0)) }.isFailure)
        assertTrue(runCatching { requirePlan(listOf(10000)) }.isFailure)
    }
}
