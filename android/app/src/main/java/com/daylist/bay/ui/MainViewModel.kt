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
import com.daylist.bay.data.sync.DevicesResponse
import com.daylist.bay.domain.ChineseDateRecognizer
import com.daylist.bay.domain.GroupedTasks
import com.daylist.bay.domain.RecognizedDate
import com.daylist.bay.domain.SharedTextDraft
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
    val deletedCount: Int = 0,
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
    val showTrashSheet: Boolean = false,
    val sharedDraft: SharedTextDraft? = null,
    val searchOpen: Boolean = false,
    val searchQuery: String = "",
    val searchFilter: String = "all",
    val searchResults: List<TaskEntity> = emptyList(),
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
    private val showTrashSheet = MutableStateFlow(false)
    private val sharedDraft = MutableStateFlow<SharedTextDraft?>(null)
    private val searchOpen = MutableStateFlow(false)
    private val searchQuery = MutableStateFlow("")
    private val searchFilter = MutableStateFlow("all")
    private val focusQuickAddSignal = MutableStateFlow(0)
    private val todayTicker = MutableStateFlow(LocalDate.now())

    val allTasks: StateFlow<List<TaskEntity>> = repo.tasksFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    val deletedTasks: StateFlow<List<TaskEntity>> = repo.deletedTasksFlow.stateIn(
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
        combine(allTasks, deletedTasks, settingsFlow, todayTicker) { tasks, del, settings, today ->
            TaskBundle(tasks, del.size, settings, TaskGrouping.group(tasks, settings, today))
        },
        combine(repo.syncStatus, repo.undoCandidate, repo.feedback) { status, undo, fb ->
            Triple(status, undo, fb)
        },
        combine(historyExpanded, quickInput, recognizedDate, selectedTaskUid) { h, q, r, s ->
            LocalUi(h, q, r, s)
        },
        combine(showTimedAddSheet, showSettingsSheet, showSyncSheet, showTrashSheet, sharedDraft) { t, s, sy, tr, sh ->
            ModalUi(t, s, sy, tr, sh)
        },
        combine(searchOpen, searchQuery, searchFilter, focusQuickAddSignal) { so, sq, sf, fs ->
            SearchUi(so, sq, sf, fs)
        }
    ) { bundle, (status, undo, fb), local, modal, srch ->
        val filtered = if (srch.open && (srch.query.isNotBlank() || srch.filter != "all")) {
            val q = srch.query.trim().lowercase()
            bundle.tasks.filter { t ->
                val okFilter = when (srch.filter) {
                    "pinned" -> t.pinned && !t.isCompleted
                    "dated" -> t.dueType != "none" && !t.isCompleted
                    "notes" -> t.description.isNotBlank()
                    "done" -> t.isCompleted
                    else -> true
                }
                okFilter && (q.isEmpty() || t.summary.lowercase().contains(q) || t.description.lowercase().contains(q))
            }.sortedWith(
                compareBy<TaskEntity> { it.isCompleted }
                    .thenBy { !it.pinned }
                    .thenBy { it.dueEpochMillis ?: Long.MAX_VALUE }
            )
        } else {
            emptyList()
        }

        MainUiState(
            grouped = bundle.grouped,
            allTasksCount = bundle.tasks.size,
            deletedCount = bundle.deletedCount,
            settings = bundle.settings,
            syncStatus = status,
            undoCandidate = undo,
            historyExpanded = local.historyExpanded,
            quickInput = local.quickInput,
            recognizedDate = local.recognizedDate,
            selectedTaskUid = local.selectedTaskUid,
            showTimedAddSheet = modal.showTimed,
            showSettingsSheet = modal.showSettings,
            showSyncSheet = modal.showSync,
            showTrashSheet = modal.showTrash,
            sharedDraft = modal.sharedDraft,
            searchOpen = srch.open,
            searchQuery = srch.query,
            searchFilter = srch.filter,
            searchResults = filtered,
            focusQuickAddSignal = srch.focusSig,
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
        app.setScreenActive(active)
        if (active) {
            val nowDate = LocalDate.now()
            if (nowDate != todayTicker.value) todayTicker.value = nowDate
            val cfg = prefs.readSyncConfig()
            if (cfg.isCloudActive) {
                viewModelScope.launch { repo.syncNow() }
            }
        }
    }

    fun syncNow() { viewModelScope.launch { repo.syncNow() } }
    fun toggleHistory() { historyExpanded.value = !historyExpanded.value }

    fun toggleSearch() {
        val next = !searchOpen.value
        searchOpen.value = next
        if (!next) {
            searchQuery.value = ""
            searchFilter.value = "all"
        }
    }

    fun setSearchQuery(q: String) { searchQuery.value = q }
    fun setSearchFilter(f: String) { searchFilter.value = f }

    fun receiveSharedText(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty()) {
            sharedDraft.value = ChineseDateRecognizer.parseSharedText(trimmed)
        }
    }

    fun dismissSharedDraft() { sharedDraft.value = null }

    fun confirmSharedDraft(title: String, body: String, dueDate: LocalDate?, dueDateTime: LocalDateTime?) {
        viewModelScope.launch {
            val res = repo.addTask(
                title = title,
                dueDate = if (dueDateTime == null) dueDate else null,
                dueInstant = dueDateTime?.atZone(ZoneId.systemDefault())?.toInstant(),
                body = body
            )
            if (res.isSuccess) {
                sharedDraft.value = null
            }
        }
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

    fun toggleComplete(uid: String) { viewModelScope.launch { repo.toggleComplete(uid) } }
    fun undoLastComplete() { viewModelScope.launch { repo.performUndo() } }

    suspend fun saveTaskDetail(uid: String, title: String, body: String, delta: TaskEditDelta): Result<TaskEntity> =
        repo.editTask(uid, title, body, delta)

    fun deleteTask(uid: String) {
        viewModelScope.launch {
            repo.deleteTask(uid)
            if (selectedTaskUid.value == uid) selectedTaskUid.value = null
        }
    }

    fun restoreTask(uid: String) { viewModelScope.launch { repo.restoreTask(uid) } }

    suspend fun exportJson(): String = repo.exportJsonString()
    suspend fun exportIcs(): String = repo.exportIcsString()
    suspend fun importJson(raw: String): Result<Pair<Int, Int>> = repo.importJsonString(raw)

    suspend fun listDevices(): Result<DevicesResponse> = repo.listPairedDevices()
    suspend fun revokeDevice(deviceId: String): Result<Unit> = repo.revokeDevice(deviceId)

    fun openTaskDetail(uid: String) { selectedTaskUid.value = uid }
    fun closeTaskDetail() { selectedTaskUid.value = null }
    fun openTimedAdd() { showTimedAddSheet.value = true }
    fun closeTimedAdd() { showTimedAddSheet.value = false }
    fun openSettings() { showSettingsSheet.value = true }
    fun closeSettings() { showSettingsSheet.value = false }
    fun openSyncSheet() { showSyncSheet.value = true }
    fun closeSyncSheet() { showSyncSheet.value = false }
    fun openTrashSheet() { showTrashSheet.value = true }
    fun closeTrashSheet() { showTrashSheet.value = false }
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

    private data class TaskBundle(
        val tasks: List<TaskEntity>,
        val deletedCount: Int,
        val settings: UserSettings,
        val grouped: GroupedTasks
    )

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
        val showTrash: Boolean,
        val sharedDraft: SharedTextDraft?
    )

    private data class SearchUi(
        val open: Boolean,
        val query: String,
        val filter: String,
        val focusSig: Int
    )
}
