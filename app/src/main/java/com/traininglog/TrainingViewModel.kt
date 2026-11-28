package com.traininglog

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class Notice(val resource: Int, val args: List<Any> = emptyList(), val label: Int? = null)

class TrainingViewModel(application: Application) : AndroidViewModel(application) {
    private val store = SettingsStore(application)
    private val database = Room.databaseBuilder(application, TrainingDatabase::class.java, "training.db").build()
    val repository = TrainingRepository(database, store)
    val backup = BackupManager(application, repository)
    val history = repository.records.map(::History).flowOn(Dispatchers.Default).retryReads()
        .stateIn(viewModelScope, SharingStarted.Lazily, History(Records.Empty))
    val settings = store.values.retryReads().stateIn(viewModelScope, SharingStarted.Lazily, Settings())
    val today = MutableStateFlow(repository.today())
    val ready = MutableStateFlow(false)
    val recoveryFailed = MutableStateFlow(false)
    val busy = MutableStateFlow(false)
    val notices = Channel<Notice>(Channel.UNLIMITED)
    private val actions = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        recover()
        viewModelScope.launch {
            for (action in actions) {
                try {
                    action()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    notify(when (error) {
                        is DuplicateExercise -> if (error.archived) R.string.duplicate_archived else R.string.duplicate
                        is IllegalArgumentException -> R.string.invalid_input
                        else -> R.string.save_error
                    })
                }
            }
        }
        viewModelScope.launch {
            while (true) {
                refreshDate()
                delay(1000)
            }
        }
    }

    fun refreshDate() { today.value = repository.today() }

    private fun <T> Flow<T>.retryReads() = retryWhen { cause, attempt ->
        if (cause !is Exception || cause is CancellationException) return@retryWhen false
        if (attempt == 0L) notify(R.string.read_error)
        delay(1500)
        true
    }

    private suspend fun awaitCurrentData() {
        check(withTimeoutOrNull(20_000) {
            val records = repository.dao.snapshot()
            val preferences = store.values.first()
            history.first { it.records == records }
            settings.first { it == preferences }
            true
        } == true)
    }

    fun recover() {
        viewModelScope.launch {
            recoveryFailed.value = false
            try {
                backup.recover()
                awaitCurrentData()
                ready.value = true
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                recoveryFailed.value = true
            }
        }
    }

    fun notify(resource: Int, vararg args: Any) { notices.trySend(Notice(resource, args.toList())) }
    fun notifyBadge(label: Int) { notices.trySend(Notice(R.string.badge_earned, label = label)) }
    fun run(action: suspend TrainingRepository.() -> Unit) {
        if (ready.value && !busy.value) actions.trySend { repository.action() }
    }

    fun exclusive(restore: Boolean = false, action: suspend () -> Unit) {
        if (!ready.value || busy.value) return
        busy.value = true
        actions.trySend {
            if (restore) ready.value = false
            try {
                action()
                if (restore) {
                    awaitCurrentData()
                    ready.value = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notify(R.string.backup_error)
                if (restore) recover()
            } finally {
                busy.value = false
            }
        }
    }
}
