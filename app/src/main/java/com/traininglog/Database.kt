package com.traininglog

import androidx.room.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class Converters {
    @TypeConverter fun encode(value: List<Int>): String = Json.encodeToString(value)
    @TypeConverter fun decode(value: String): List<Int> = Json.decodeFromString(value)
}

@Entity
data class RestoreMarker(@PrimaryKey val slot: Int = 0, val operation: String)

data class DaySetCount(val date: String, val sets: Long)

@Dao
interface TrainingDao {
    @Query("SELECT * FROM Exercise ORDER BY id") suspend fun exercises(): List<Exercise>
    @Query("SELECT * FROM WorkoutDay ORDER BY id") suspend fun days(): List<WorkoutDay>
    @Query("SELECT * FROM WorkoutExercise ORDER BY id") suspend fun cards(): List<WorkoutExercise>
    @Query("SELECT * FROM WorkoutSet ORDER BY id") suspend fun sets(): List<WorkoutSet>
    @Query("SELECT * FROM RecordDraft ORDER BY id") suspend fun drafts(): List<RecordDraft>
    @Query("SELECT * FROM Template ORDER BY id") suspend fun templates(): List<Template>
    @Query("SELECT * FROM TemplateExercise ORDER BY id") suspend fun templateCards(): List<TemplateExercise>

    @Query("SELECT * FROM Exercise WHERE id = :id") suspend fun exercise(id: String): Exercise?
    @Query("SELECT * FROM Exercise WHERE normalizedName = :name") suspend fun byName(name: String): Exercise?
    @Query("SELECT * FROM WorkoutDay WHERE date = :date") suspend fun day(date: String): WorkoutDay?
    @Query("SELECT date FROM WorkoutDay WHERE id = :id") suspend fun date(id: String): String
    @Query("SELECT * FROM WorkoutExercise WHERE id = :id") suspend fun card(id: String): WorkoutExercise?
    @Query("SELECT * FROM WorkoutExercise WHERE workoutDayId = :day ORDER BY position, id")
    suspend fun dayCards(day: String): List<WorkoutExercise>
    @Query("SELECT * FROM WorkoutSet WHERE workoutExerciseId = :card ORDER BY position")
    suspend fun cardSets(card: String): List<WorkoutSet>
    @Query("SELECT * FROM WorkoutSet WHERE id = :id") suspend fun set(id: String): WorkoutSet?
    @Query("SELECT * FROM RecordDraft WHERE workoutExerciseId = :card") suspend fun draft(card: String): RecordDraft?
    @Query("SELECT * FROM Template WHERE id = :id") suspend fun template(id: String): Template?

    @Query("""
        SELECT s.* FROM WorkoutSet s JOIN WorkoutExercise c ON c.id = s.workoutExerciseId
        JOIN WorkoutDay d ON d.id = c.workoutDayId
        WHERE c.exerciseId = :exercise AND d.date < :before AND d.date = (
            SELECT MAX(d2.date) FROM WorkoutDay d2 JOIN WorkoutExercise c2 ON c2.workoutDayId = d2.id
            JOIN WorkoutSet s2 ON s2.workoutExerciseId = c2.id
            WHERE c2.exerciseId = :exercise AND d2.date < :before)
        ORDER BY s.position
    """)
    suspend fun previous(exercise: String, before: String): List<WorkoutSet>

    @Query("""
        SELECT d.date, COUNT(*) AS sets
        FROM WorkoutSet s JOIN WorkoutExercise c ON c.id = s.workoutExerciseId
        JOIN WorkoutDay d ON d.id = c.workoutDayId
        WHERE d.date <= :today GROUP BY d.date
    """)
    suspend fun activityCounts(today: String): List<DaySetCount>

    @Upsert suspend fun put(value: Exercise)
    @Upsert suspend fun put(value: WorkoutDay)
    @Upsert suspend fun put(value: WorkoutExercise)
    @Upsert suspend fun put(value: RecordDraft)
    @Upsert suspend fun put(value: Template)
    @Upsert suspend fun put(value: RestoreMarker)
    @Insert suspend fun insertSets(values: List<WorkoutSet>)
    @Insert suspend fun insertTemplateCards(values: List<TemplateExercise>)
    @Update suspend fun update(value: WorkoutSet)
    @Query("DELETE FROM RecordDraft WHERE workoutExerciseId = :card") suspend fun deleteDraft(card: String)
    @Query("DELETE FROM WorkoutSet WHERE id = :id") suspend fun deleteSet(id: String)
    @Query("DELETE FROM WorkoutExercise WHERE id = :id") suspend fun deleteCard(id: String)
    @Query("DELETE FROM WorkoutDay WHERE date = :date") suspend fun deleteDay(date: String)
    @Query("DELETE FROM TemplateExercise WHERE templateId = :id") suspend fun deleteTemplateCards(id: String)
    @Query("DELETE FROM Template WHERE id = :id") suspend fun deleteTemplate(id: String)
    @Query("DELETE FROM WorkoutDay") suspend fun clearDays()
    @Query("DELETE FROM Template") suspend fun clearTemplates()
    @Query("DELETE FROM Exercise") suspend fun clearExercises()
    @Query("SELECT operation FROM RestoreMarker WHERE slot = 0") suspend fun restoreOperation(): String?

    @Transaction
    suspend fun snapshot() = Records(exercises(), days(), cards(), sets(), drafts(), templates(), templateCards())
}

@Database(
    entities = [Exercise::class, WorkoutDay::class, WorkoutExercise::class, WorkoutSet::class,
        RecordDraft::class, Template::class, TemplateExercise::class, RestoreMarker::class],
    version = 1, exportSchema = true
)
@TypeConverters(Converters::class)
abstract class TrainingDatabase : RoomDatabase() {
    abstract fun dao(): TrainingDao
}
