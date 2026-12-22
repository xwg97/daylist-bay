package com.daylist.bay.ui

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.daylist.bay.DayListApp
import com.daylist.bay.data.local.TaskEntity
import com.daylist.bay.data.prefs.SyncConfig
import com.daylist.bay.data.prefs.UserSettings
import com.daylist.bay.data.repo.SyncStatus
import com.daylist.bay.data.repo.TaskEditDelta
import com.daylist.bay.data.repo.UndoCandidate
import com.daylist.bay.domain.ChineseDateRecognizer
import com.daylist.bay.domain.GroupedTasks
import com.daylist.bay.domain.RecognizedDate
import com.daylist.bay.domain.TaskGrouping
import com.daylist.bay.sync.SyncWorker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

data class MainUiState(
    val grouped: GroupedTasks = GroupedTasks(emptyList(), emptyList(), emptyList(), 0),
    val allTasksCount: Int = 0,
    val settings: UserSettings = UserSettings(),
    val syncStatus: SyncStatus = SyncStatus(),
    val undoCandidate: UndoCandidate? = null,
    val historyExpanded: Boolean = false,
    val quickInput: String = "",
    val recognizedDate: RecognizedDate? = null,
    val selectedTaskUid: String? = null,
    val showTimedAddSheet: Boolean = false,
    val showSettingsSheet: Boolean = false,
    val showSyncSheet: Boolean = false,
    val focusQuickAddSignal: Int = 0,
    val feedbackMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as DayListApp
    private val repo = app.repository
    private val prefs = app.prefs

    private val historyExpanded = MutableStateFlow(false)
    private val quickInput = MutableStateFlow("")
    private val recognizedDate = MutableStateFlow<RecognizedDate?>(null)
    private val ignoredDateText = MutableStateFlow<String?>(null)
    private val selectedTaskUid = MutableStateFlow<String?>(null)
    private val showTimedAddSheet = MutableStateFlow(false)
    private val showSettingsSheet = MutableStateFlow(false)
    private val showSyncSheet = MutableStateFlow(false)
    private val focusQuickAddSignal = MutableStateFlow(0)
    private val todayTicker = MutableStateFlow(LocalDate.now())

    val allTasks: StateFlow<List<TaskEntity>> = repo.tasksFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val settingsFlow: StateFlow<UserSettings> = prefs.settingsFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        UserSettings()
    )

    val uiState: StateFlow<MainUiState> = combine(
        combine(allTasks, settingsFlow, todayTicker) { tasks, settings, today ->
            Triple(tasks, settings, TaskGrouping.group(tasks, settings, today))
        },
        combine(repo.syncStatus, repo.undoCandidate, repo.feedback) { status, undo, fb ->
            Triple(status, undo, fb)
        },
        combine(historyExpanded, quickInput, recognizedDate, selectedTaskUid) { h, q, r, s ->
            LocalUi(h, q, r, s)
        },
        combine(showTimedAddSheet, showSettingsSheet, showSyncSheet, focusQuickAddSignal) { t, s, sy, f ->
            ModalUi(t, s, sy, f)
        }
    ) { (tasks, settings, grouped), (status, undo, fb), local, modal ->
        MainUiState(
            grouped = grouped,
            allTasksCount = tasks.size,
            settings = settings,
            syncStatus = status,
            undoCandidate = undo,
            historyExpanded = local.historyExpanded,
            quickInput = local.quickInput,
            recognizedDate = local.recognizedDate,
            selectedTaskUid = local.selectedTaskUid,
            showTimedAddSheet = modal.showTimed,
            showSettingsSheet = modal.showSettings,
            showSyncSheet = modal.showSync,
            focusQuickAddSignal = modal.focusSig,
            feedbackMessage = fb
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MainUiState())

    private var foregroundActive = false

    init {
        viewModelScope.launch {
            while (isActive) {
                val intervalMs = (settingsFlow.value.foregroundPollSeconds.coerceAtLeast(15)) * 1000L
                delay(intervalMs)
                val nowDate = LocalDate.now()
                if (nowDate != todayTicker.value) todayTicker.value = nowDate
                if (foregroundActive && prefs.readSyncConfig().isWebDavReady) {
                    repo.syncNow()
                }
            }
        }
    }

    fun setForegroundActive(active: Boolean) {
        foregroundActive = active
        if (active) {
            val nowDate = LocalDate.now()
            if (nowDate != todayTicker.value) todayTicker.value = nowDate
            val cfg = prefs.readSyncConfig()
            if (cfg.isRelayReady) {
                repo.startRealtime()
            }
            if (cfg.isCloudActive) {
                viewModelScope.launch { repo.syncNow() }
            }
        } else {
            repo.stopRealtime()
        }
    }

    fun syncNow() {
        viewModelScope.launch { repo.syncNow() }
    }

    fun toggleHistory() {
        historyExpanded.value = !historyExpanded.value
    }

    fun onQuickInputChange(text: String) {
        quickInput.value = text
        if (ignoredDateText.value != null && ignoredDateText.value != text) {
            ignoredDateText.value = null
        }
        recognizedDate.value = if (ignoredDateText.value == text) null else ChineseDateRecognizer.recognize(text)
    }

    fun ignoreRecognizedDate() {
        ignoredDateText.value = quickInput.value
        recognizedDate.value = null
    }

    fun submitQuickAdd() {
        val raw = quickInput.value.trim()
        if (raw.isEmpty()) return
        val rec = recognizedDate.value
        if (rec != null) {
            val fresh = ChineseDateRecognizer.recognize(raw)
            if (fresh != null && fresh.manual) {
                showTimedAddSheet.value = true
                return
            }
            if (fresh != null && (fresh.dueDate != rec.dueDate || fresh.dueDateTime != rec.dueDateTime)) {
                recognizedDate.value = fresh
                return
            }
        }
        viewModelScope.launch {
            val res = repo.addTask(
                title = raw,
                dueDate = rec?.dueDate,
                dueInstant = rec?.dueDateTime?.atZone(ZoneId.systemDefault())?.toInstant()
            )
            if (res.isSuccess) {
                quickInput.value = ""
                recognizedDate.value = null
                ignoredDateText.value = null
            }
        }
    }

    fun addTimedTask(title: String, dueDate: LocalDate?, dueDateTime: LocalDateTime?, freq: String?) {
        viewModelScope.launch {
            val res = repo.addTask(
                title = title,
                dueDate = if (dueDateTime == null) dueDate else null,
                dueInstant = dueDateTime?.atZone(ZoneId.systemDefault())?.toInstant(),
                freq = if (dueDateTime != null) freq else null
            )
            if (res.isSuccess) {
                quickInput.value = ""
                recognizedDate.value = null
                ignoredDateText.value = null
                showTimedAddSheet.value = false
            }
        }
    }

    fun toggleComplete(uid: String) {
        viewModelScope.launch { repo.toggleComplete(uid) }
    }

    fun undoLastComplete() {
        viewModelScope.launch { repo.performUndo() }
    }

    suspend fun saveTaskDetail(uid: String, title: String, body: String, delta: TaskEditDelta): Result<TaskEntity> =
        repo.editTask(uid, title, body, delta)

    fun deleteTask(uid: String) {
        viewModelScope.launch {
            repo.deleteTask(uid)
            if (selectedTaskUid.value == uid) selectedTaskUid.value = null
        }
    }

    fun openTaskDetail(uid: String) { selectedTaskUid.value = uid }
    fun closeTaskDetail() { selectedTaskUid.value = null }
    fun openTimedAdd() { showTimedAddSheet.value = true }
    fun closeTimedAdd() { showTimedAddSheet.value = false }
    fun openSettings() { showSettingsSheet.value = true }
    fun closeSettings() { showSettingsSheet.value = false }
    fun openSyncSheet() { showSyncSheet.value = true }
    fun closeSyncSheet() { showSyncSheet.value = false }
    fun triggerQuickAddFocus() { focusQuickAddSignal.value += 1 }
    fun dismissFeedback() { repo.clearFeedback() }
    fun readSyncConfig(): SyncConfig = prefs.readSyncConfig()

    private fun deviceLabel(): String = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android 日笺" }

    suspend fun pairByQr(rawQr: String): Result<Unit> = repo.pairByQr(rawQr, deviceLabel())

    suspend fun registerRelay(url: String, user: String, pass: String): Result<Unit> {
        val reg = repo.registerRelay(url, user, pass, deviceLabel())
        return reg.fold(
            onSuccess = { cfg -> repo.applySyncConfig(cfg, resetCursor = true) },
            onFailure = { Result.failure(it) }
        )
    }

    suspend fun loginRelay(url: String, user: String, pass: String): Result<Unit> {
        val log = repo.loginRelay(url, user, pass, deviceLabel())
        return log.fold(
            onSuccess = { cfg -> repo.applySyncConfig(cfg, resetCursor = true) },
            onFailure = { Result.failure(it) }
        )
    }

    suspend fun saveWebDav(url: String, user: String, pass: String, passphrase: String): Result<Unit> =
        repo.testAndSaveWebDav(url, user, pass, passphrase)

    suspend fun switchOffline(): Result<Unit> =
        repo.applySyncConfig(SyncConfig(mode = SyncConfig.MODE_OFFLINE), resetCursor = false)

    fun updateSettings(transform: (UserSettings) -> UserSettings) {
        viewModelScope.launch {
            prefs.updateSettings(transform)
            val updated = prefs.getSettings()
            SyncWorker.ensurePeriodic(app, updated.syncIntervalMinutes)
            repo.refreshSideEffects()
        }
    }

    private data class LocalUi(
        val historyExpanded: Boolean,
        val quickInput: String,
        val recognizedDate: RecognizedDate?,
        val selectedTaskUid: String?
    )

    private data class ModalUi(
        val showTimed: Boolean,
        val showSettings: Boolean,
        val showSync: Boolean,
        val focusSig: Int
    )
}
