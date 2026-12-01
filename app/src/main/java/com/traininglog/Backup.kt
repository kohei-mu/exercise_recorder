package com.traininglog

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

@Serializable
data class Backup(val schemaVersion: Int, val exportedAt: String, val appVersion: String,
                  val data: Records, val settings: Settings)

@Serializable
internal data class RestoreJournal(val operation: String, val settings: Settings)

object BackupCodec {
    private val json = Json { encodeDefaults = true; explicitNulls = true }
    fun encode(value: Backup) = json.encodeToString(value)
    fun decode(text: String): Backup {
        val root = json.parseToJsonElement(text).jsonObject
        checkTypes(Backup.serializer().descriptor, root)
        return json.decodeFromJsonElement(Backup.serializer(), root).also(::validate)
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun checkTypes(type: SerialDescriptor, value: JsonElement) {
        if (value === JsonNull) {
            require(type.isNullable)
            return
        }
        when (type.kind) {
            StructureKind.CLASS -> {
                require(value is JsonObject)
                require(value.size == type.elementsCount)
                for (index in 0 until type.elementsCount) {
                    checkTypes(type.getElementDescriptor(index), value.getValue(type.getElementName(index)))
                }
            }
            StructureKind.LIST -> {
                require(value is JsonArray)
                value.forEach { checkTypes(type.getElementDescriptor(0), it) }
            }
            PrimitiveKind.STRING, SerialKind.ENUM -> require(value is JsonPrimitive && value.isString)
            else -> require(value is JsonPrimitive && !value.isString)
        }
    }

    fun validate(value: Backup) {
        require(value.schemaVersion == 1 && value.settings.valid() && value.appVersion.isNotBlank())
        Instant.parse(value.exportedAt)
        val data = value.data
        fun uuid(value: String) = require(UUID.fromString(value).toString() == value)
        fun <T> unique(values: List<T>) = require(values.distinct().size == values.size)
        fun ids(values: List<String>): Set<String> {
            unique(values)
            values.forEach(::uuid)
            return values.toSet()
        }
        val exercises = ids(data.exercises.map { it.id })
        val days = ids(data.workoutDays.map { it.id })
        val cards = ids(data.workoutExercises.map { it.id })
        val templates = ids(data.templates.map { it.id })
        ids(data.workoutSets.map { it.id })
        val drafts = ids(data.recordDrafts.map { it.id })
        ids(data.templateExercises.map { it.id })
        unique(data.exercises.map { it.normalizedName })
        unique(data.workoutDays.map { it.date })
        unique(data.workoutExercises.map { it.workoutDayId to it.exerciseId })
        unique(data.workoutSets.map { it.workoutExerciseId to it.position })
        unique(data.recordDrafts.map { it.workoutExerciseId })
        unique(data.templateExercises.map { it.templateId to it.exerciseId })
        val sourceIds = ids(data.workoutSets.mapNotNull { it.sourceDraftId })
        require(sourceIds.none { it in drafts })
        data.exercises.forEach {
            require(it.name == it.name.trim() && it.name.length in 1..80 && normalized(it.name) == it.normalizedName)
            require((it.category?.length ?: 0) <= 40 && (it.note?.length ?: 0) <= 1000)
            require(it.defaultReps == null || it.defaultReps in 1..9999)
            require(it.defaultSetCount == null || it.defaultSetCount in 1..999)
        }
        data.workoutDays.forEach {
            val date = LocalDate.parse(it.date)
            require(date.year in 1..9999 && date.toString() == it.date && (it.note?.length ?: 0) <= 1000)
        }
        data.workoutExercises.forEach {
            require(it.exerciseId in exercises && it.workoutDayId in days && it.position >= 0)
            requirePlan(it.plannedReps)
        }
        data.workoutSets.forEach {
            require(it.workoutExerciseId in cards && it.position >= 0 && it.reps in 1..9999)
        }
        require(data.workoutSets.groupingBy { it.workoutExerciseId }.eachCount().values.all { it <= 999 })
        require(data.recordDrafts.map { it.workoutExerciseId }.toSet() == cards)
        data.recordDrafts.forEach { require(it.currentReps in 0..9999) }
        data.templates.forEach { require(it.name == it.name.trim() && it.name.length in 1..80) }
        require(data.templateExercises.map { it.templateId }.toSet() == templates)
        data.templateExercises.forEach {
            require(it.exerciseId in exercises && it.position >= 0)
            requirePlan(it.plannedReps)
        }
    }
}

// Leave ordinary gaps intact and reclaim space for appending when imported positions are near the limit.
private fun Records.withSafePositions(): Records = copy(
    workoutExercises = workoutExercises.groupBy { it.workoutDayId }.values.flatMap { cards ->
        if (cards.any { it.position >= Int.MAX_VALUE - 999 }) {
            cards.sortedWith(compareBy({ it.position }, { it.id }))
                .mapIndexed { position, card -> card.copy(position = position) }
        } else cards
    },
    workoutSets = workoutSets.groupBy { it.workoutExerciseId }.values.flatMap { sets ->
        if (sets.any { it.position >= Long.MAX_VALUE - 999 }) {
            sets.sortedBy { it.position }.mapIndexed { position, set -> set.copy(position = position.toLong()) }
        } else sets
    }
)

class BackupManager(context: Context, private val repository: TrainingRepository) {
    private val resolver = context.contentResolver
    private val journal = AtomicFile(File(context.noBackupFilesDir, "training-restore.json"))

    suspend fun recover() = repository.writeLock.withLock {
        withContext(Dispatchers.IO) { recoverLocked() }
    }

    private suspend fun recoverLocked() {
        if (!journal.baseFile.exists() && !File("${journal.baseFile.path}.bak").exists()) return
        val pending = Json.decodeFromString<RestoreJournal>(journal.readFully().decodeToString())
        if (repository.dao.restoreOperation() == pending.operation) repository.settings.write(pending.settings)
        journal.delete()
    }

    suspend fun export(uri: Uri) = repository.writeLock.withLock {
        withContext(Dispatchers.IO) {
            val backup = Backup(1, Instant.now().toString(), BuildConfig.VERSION_NAME, repository.dao.snapshot(),
                repository.settings.values.first())
            requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use {
                it.write(BackupCodec.encode(backup))
            }
        }
    }

    suspend fun read(uri: Uri): Backup = withContext(Dispatchers.IO) {
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        val stream = requireNotNull(resolver.openInputStream(uri))
        InputStreamReader(stream, decoder).buffered().use {
            val buffer = CharArray(8192)
            val text = StringBuilder()
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                require(text.length + count <= 64 * 1024 * 1024)
                text.append(buffer, 0, count)
            }
            BackupCodec.decode(text.toString())
        }
    }

    suspend fun restore(value: Backup, afterJournal: () -> Unit = {}, afterCommit: () -> Unit = {}) =
        repository.writeLock.withLock {
            withContext(Dispatchers.IO) {
                BackupCodec.validate(value)
                val records = value.data.withSafePositions()
                recoverLocked()
                val pending = RestoreJournal(id(), value.settings)
                val stream = journal.startWrite()
                try {
                    stream.write(Json.encodeToString(pending).encodeToByteArray())
                    journal.finishWrite(stream)
                } catch (exception: Exception) {
                    journal.failWrite(stream)
                    throw exception
                }
                afterJournal()
                repository.writeRecordsLocked {
                    with(repository.dao) {
                        clearDays()
                        clearTemplates()
                        clearExercises()
                        records.exercises.forEach { put(it) }
                        records.workoutDays.forEach { put(it) }
                        records.workoutExercises.forEach { put(it) }
                        insertSets(records.workoutSets)
                        records.recordDrafts.forEach { put(it) }
                        records.templates.forEach { put(it) }
                        insertTemplateCards(records.templateExercises)
                        put(RestoreMarker(operation = pending.operation))
                    }
                }
                afterCommit()
                recoverLocked()
            }
        }
}
