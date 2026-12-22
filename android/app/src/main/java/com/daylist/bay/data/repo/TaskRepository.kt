package com.daylist.bay.data.repo

import com.daylist.bay.data.crypto.E2eeCrypto
import com.daylist.bay.data.local.TaskDao
import com.daylist.bay.data.local.TaskEntity
import com.daylist.bay.data.prefs.PreferencesRepository
import com.daylist.bay.data.prefs.SyncConfig
import com.daylist.bay.data.sync.DevicesResponse
import com.daylist.bay.data.sync.RelaySyncClient
import com.daylist.bay.data.sync.SyncException
import com.daylist.bay.data.sync.WebDavE2eeClient
import com.daylist.bay.reminder.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.WebSocket
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class SyncStatus(
    val syncing: Boolean = false,
    val isCloud: Boolean = false,
    val realtimeConnected: Boolean = false,
    val message: String = "本机离线",
    val isError: Boolean = false
)

data class UndoCandidate(
    val uid: String,
    val previous: TaskEntity,
    val label: String = "已完成"
)

sealed interface DueEdit {
    data object Unchanged : DueEdit
    data object Clear : DueEdit
    data class DateOnly(val date: LocalDate) : DueEdit
    data class DateTime(val instant: Instant) : DueEdit
}

sealed interface LeadEdit {
    data object Unchanged : LeadEdit
    data object Disabled : LeadEdit
    data object Default : LeadEdit
    data class Minutes(val minutes: Int) : LeadEdit
}

data class TaskEditDelta(
    val due: DueEdit = DueEdit.Unchanged,
    val priority: Int? = null,
    val pinned: Boolean? = null,
    val lead: LeadEdit = LeadEdit.Unchanged,
    val rruleChanged: Boolean = false,
    val rrule: String? = null
)

/**
 * Local-First repository: all mutations commit immediately to local Room SQLite,
 * refresh the desktop widget and exact alarms instantly, and sync asynchronously
 * using E2EE Relay (REST + WebSocket realtime push) or E2EE WebDAV.
 */
class TaskRepository(
    private val dao: TaskDao,
    private val prefs: PreferencesRepository,
    private val reminders: ReminderScheduler,
    private val onTasksChanged: suspend () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()

    val tasksFlow: Flow<List<TaskEntity>> = dao.observeAll()
    val deletedTasksFlow: Flow<List<TaskEntity>> = dao.observeDeleted()

    private val _syncStatus = MutableStateFlow(SyncStatus())
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private val _undoCandidate = MutableStateFlow<UndoCandidate?>(null)
    val undoCandidate: StateFlow<UndoCandidate?> = _undoCandidate.asStateFlow()

    private val _feedback = MutableStateFlow<String?>(null)
    val feedback: StateFlow<String?> = _feedback.asStateFlow()

    private var undoTimerJob: Job? = null
    private var activeWs: WebSocket? = null
    private var wsReconnectJob: Job? = null
    @Volatile
    private var realtimeDesired = false

    init {
        val cfg = prefs.readSyncConfig()
        _syncStatus.value = SyncStatus(
            isCloud = cfg.isCloudActive,
            message = when {
                cfg.isRelayReady -> "实时同步"
                cfg.isWebDavReady -> "加密网盘"
                else -> "本机离线"
            }
        )
    }

    fun clearFeedback() {
        _feedback.value = null
    }

    fun startRealtime() {
        realtimeDesired = true
        connectWebSocketIfNeeded()
    }

    fun stopRealtime() {
        realtimeDesired = false
        wsReconnectJob?.cancel()
        wsReconnectJob = null
        activeWs?.close(1000, "background")
        activeWs = null
        _syncStatus.value = _syncStatus.value.copy(realtimeConnected = false)
    }

    /** Called by ConnectivityManager when network switches (Wi-Fi <-> 5G) or recovers. */
    fun onNetworkAvailable() {
        val cfg = prefs.readSyncConfig()
        if (!cfg.isCloudActive) return
        if (cfg.isRelayReady && realtimeDesired) {
            wsReconnectJob?.cancel()
            activeWs?.cancel()
            activeWs = null
            connectWebSocketIfNeeded()
        }
        scope.launch { syncNow() }
    }

    suspend fun listPairedDevices(): Result<DevicesResponse> = withContext(Dispatchers.IO) {
        val cfg = prefs.readSyncConfig()
        if (!cfg.isRelayReady) return@withContext Result.failure(IllegalStateException("当前未连接日笺实时同步"))
        runCatching { RelaySyncClient(cfg.serverUrl, cfg.accessToken).listDevices() }
    }

    suspend fun revokeDevice(deviceId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cfg = prefs.readSyncConfig()
        if (!cfg.isRelayReady) return@withContext Result.failure(IllegalStateException("当前未连接日笺实时同步"))
        runCatching {
            RelaySyncClient(cfg.serverUrl, cfg.accessToken).deleteDevice(deviceId)
            Unit
        }
    }

    private fun connectWebSocketIfNeeded() {
        val cfg = prefs.readSyncConfig()
        if (!realtimeDesired || !cfg.isRelayReady) return
        if (activeWs != null) return

        runCatching {
            val client = RelaySyncClient(cfg.serverUrl, cfg.accessToken)
            activeWs = client.openRealtimeWebSocket(
                onConnected = {
                    _syncStatus.value = _syncStatus.value.copy(
                        isCloud = true,
                        realtimeConnected = true,
                        message = "实时已连接",
                        isError = false
                    )
                },
                onRemoteSeq = { remoteSeq ->
                    scope.launch {
                        if (remoteSeq > prefs.getSyncCursor()) {
                            syncNow()
                        }
                    }
                },
                onClosed = {
                    activeWs = null
                    _syncStatus.value = _syncStatus.value.copy(realtimeConnected = false)
                    if (realtimeDesired) {
                        scheduleWsReconnect()
                    }
                }
            )
        }.onFailure {
            activeWs = null
            if (realtimeDesired) scheduleWsReconnect()
        }
    }

    private fun scheduleWsReconnect() {
        wsReconnectJob?.cancel()
        wsReconnectJob = scope.launch {
            delay(3000L)
            if (realtimeDesired) connectWebSocketIfNeeded()
        }
    }

    suspend fun applySyncConfig(config: SyncConfig, resetCursor: Boolean = true): Result<Unit> =
        withContext(Dispatchers.IO) {
            stopRealtime()
            prefs.saveSyncConfig(config)
            if (resetCursor) {
                prefs.setSyncCursor(0L)
                prefs.setWebDavEtags(emptyMap())
                dao.markAllDirty()
            }
            clearUndo()
            if (config.isRelayReady) {
                startRealtime()
                syncNow()
            } else if (config.isWebDavReady) {
                syncNow()
            } else {
                _syncStatus.value = SyncStatus(isCloud = false, message = "本机离线")
                refreshSideEffects()
                Result.success(Unit)
            }
        }

    suspend fun registerRelay(serverUrl: String, username: String, passphrase: String, deviceName: String): Result<SyncConfig> =
        withContext(Dispatchers.IO) {
            runCatching { RelaySyncClient(serverUrl).register(username, passphrase, deviceName) }
        }

    suspend fun loginRelay(serverUrl: String, username: String, passphrase: String, deviceName: String): Result<SyncConfig> =
        withContext(Dispatchers.IO) {
            runCatching { RelaySyncClient(serverUrl).login(username, passphrase, deviceName) }
        }

    suspend fun pairByQr(rawQr: String, deviceName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cfg = RelaySyncClient.parsePairingQr(rawQr, deviceName)
                applySyncConfig(cfg, resetCursor = true).getOrThrow()
            }
        }

    suspend fun testAndSaveWebDav(url: String, user: String, pass: String, passphrase: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val salt = E2eeCrypto.webdavSaltForUser(user)
                val keys = E2eeCrypto.deriveKeys(passphrase, salt)
                WebDavE2eeClient(url, user, pass, keys.dataKey).testConnection()
                val cfg = SyncConfig(
                    mode = SyncConfig.MODE_WEBDAV,
                    webdavUrl = url.trim().trimEnd('/') + "/",
                    webdavUser = user.trim(),
                    webdavPass = pass,
                    kdfSaltB64 = salt,
                    dataKeyB64 = E2eeCrypto.b64uEncode(keys.dataKey)
                )
                applySyncConfig(cfg, resetCursor = true).getOrThrow()
            }
        }

    suspend fun syncNow(): Result<Unit> = withContext(Dispatchers.IO) {
        val cfg = prefs.readSyncConfig()
        if (!cfg.isCloudActive) {
            _syncStatus.value = SyncStatus(isCloud = false, message = "本机离线")
            refreshSideEffects()
            return@withContext Result.success(Unit)
        }

        syncMutex.withLock {
            _syncStatus.value = _syncStatus.value.copy(
                syncing = true,
                isCloud = true,
                message = "同步中…",
                isError = false
            )
            try {
                if (cfg.isRelayReady) {
                    syncRelayInternal(cfg)
                    val wsUp = _syncStatus.value.realtimeConnected
                    _syncStatus.value = SyncStatus(
                        syncing = false,
                        isCloud = true,
                        realtimeConnected = wsUp,
                        message = if (wsUp) "实时已连接" else "已同步",
                        isError = false
                    )
                } else if (cfg.isWebDavReady) {
                    syncWebDavInternal(cfg)
                    _syncStatus.value = SyncStatus(
                        syncing = false,
                        isCloud = true,
                        realtimeConnected = false,
                        message = "网盘已同步",
                        isError = false
                    )
                }
                prefs.setLastSyncMillis(System.currentTimeMillis())
                refreshSideEffects()
                Result.success(Unit)
            } catch (ex: Exception) {
                val msg = (ex.message ?: "网络异常，已保存在本机").take(70)
                _syncStatus.value = _syncStatus.value.copy(
                    syncing = false,
                    isCloud = true,
                    message = msg,
                    isError = true
                )
                Result.failure(ex)
            }
        }
    }

    private suspend fun syncRelayInternal(cfg: SyncConfig, depth: Int = 0) {
        val client = RelaySyncClient(cfg.serverUrl, cfg.accessToken)
        val dataKey = E2eeCrypto.b64uDecode(cfg.dataKeyB64)

        // 1. Pull incremental encrypted items
        while (true) {
            val cursor = prefs.getSyncCursor()
            val res = client.pull(cursor)
            for (item in res.items) {
                val decrypted = E2eeCrypto.decryptTask(dataKey, item.itemId, item.version, item.ciphertext)
                var remote = TaskEntity.fromPayloadJson(
                    decrypted,
                    version = item.version,
                    baseVersion = item.version,
                    dirty = false
                )
                if (item.deleted && remote.deletedEpochMillis == null) {
                    remote = remote.copy(deletedEpochMillis = item.updatedAt.takeIf { it > 0 } ?: System.currentTimeMillis())
                }
                applyRemoteWithConflictPreserve(remote)
            }
            prefs.setSyncCursor(res.cursor)
            if (!res.hasMore) break
        }

        // 2. Push dirty local items in batches of 200 (staying well under server 500-item batch limit)
        val dirty = dao.getDirty()
        if (dirty.isNotEmpty()) {
            var hadConflicts = false
            var madeProgress = false
            for (chunk in dirty.chunked(200)) {
                val arr = JSONArray()
                for (t in chunk) {
                    val ct = E2eeCrypto.encryptTask(dataKey, t.uid, t.version, t.toPayloadJson())
                    arr.put(
                        JSONObject().apply {
                            put("item_id", t.uid)
                            put("base_version", t.baseVersion)
                            put("version", t.version)
                            put("deleted", t.isDeleted)
                            put("ciphertext", ct)
                        }
                    )
                }
                val pushRes = client.push(arr)
                for (acc in pushRes.accepted) {
                    dao.markSynced(acc.itemId, acc.version)
                    dao.advanceBaseVersion(acc.itemId, acc.version)
                }
                if (pushRes.accepted.isNotEmpty()) madeProgress = true
                if (pushRes.conflicts.isNotEmpty()) {
                    hadConflicts = true
                    madeProgress = true
                    for (conf in pushRes.conflicts) {
                        if (conf.ciphertext.isNotBlank()) {
                            val dec = E2eeCrypto.decryptTask(dataKey, conf.itemId, conf.serverVersion, conf.ciphertext)
                            val remote = TaskEntity.fromPayloadJson(
                                dec,
                                version = conf.serverVersion,
                                baseVersion = conf.serverVersion,
                                dirty = false
                            )
                            applyRemoteWithConflictPreserve(remote)
                        }
                    }
                }
            }
            if ((hadConflicts || (madeProgress && dao.getDirty().isNotEmpty())) && depth < 3) {
                // Next pass pushes conflict copies or follow-up edits made while pushing
                syncRelayInternal(cfg, depth + 1)
            }
        }
    }

    private suspend fun syncWebDavInternal(cfg: SyncConfig) {
        val dataKey = E2eeCrypto.b64uDecode(cfg.dataKeyB64)
        val client = WebDavE2eeClient(cfg.webdavUrl, cfg.webdavUser, cfg.webdavPass, dataKey)
        val myDev = prefs.deviceId()
        val etags = prefs.getWebDavEtags()

        val peers = client.fetchPeerSnapshots(myDev, etags)
        for (remote in peers) {
            mergeWebDavRecord(remote)
        }
        prefs.setWebDavEtags(etags)

        val dirty = dao.getDirty()
        if (dirty.isNotEmpty() || etags.isEmpty()) {
            val all = dao.getAllIncludingDeleted()
            client.uploadMySnapshot(myDev, all)
            for (t in dirty) {
                dao.markSynced(t.uid, t.version)
            }
        }
    }

    private suspend fun applyRemoteWithConflictPreserve(remote: TaskEntity) {
        val local = dao.getByUid(remote.uid)
        val myDev = prefs.deviceId()
        if (local != null) {
            // 1. Ignore stale or already-applied version (e.g. pull echo of our own earlier push)
            if (remote.version <= local.baseVersion) return
            if (local.dirty) {
                // 2. Echo of our own earlier edit while a newer local edit is pending
                if (remote.deviceId == myDev && remote.version < local.version) {
                    if (remote.version > local.baseVersion) {
                        dao.upsert(local.copy(baseVersion = remote.version))
                    }
                    return
                }
                // 3. Exact same version & content from ourselves -> just clear dirty
                if (
                    remote.deviceId == myDev &&
                    remote.version == local.version &&
                    local.summary == remote.summary &&
                    local.description == remote.description &&
                    local.isDeleted == remote.isDeleted
                ) {
                    dao.upsert(local.copy(baseVersion = remote.version, dirty = false))
                    return
                }
                // 4. Genuine concurrent edit from another device -> preserve conflict copy
                if (!local.isDeleted && !remote.isDeleted &&
                    (local.summary != remote.summary || local.description != remote.description)
                ) {
                    val copy = local.copy(
                        uid = UUID.randomUUID().toString(),
                        summary = "${local.summary}（冲突副本）",
                        version = 1L,
                        baseVersion = 0L,
                        dirty = true,
                        updatedAtMillis = System.currentTimeMillis(),
                        deviceId = myDev
                    )
                    dao.upsert(copy)
                    _feedback.value = "检测到并发编辑，已保留冲突副本"
                }
            }
        }
        if (remote.isCompleted || remote.isDeleted) {
            reminders.cancelTaskNotificationsAndAlarms(remote.uid)
        }
        dao.upsert(remote.copy(baseVersion = remote.version, dirty = false))
    }

    private suspend fun mergeWebDavRecord(remote: TaskEntity) {
        val local = dao.getByUid(remote.uid)
        if (local == null) {
            dao.upsert(remote.copy(baseVersion = remote.version, dirty = false))
            return
        }
        val remoteNewer = remote.version > local.version ||
            (remote.version == local.version && remote.updatedAtMillis > local.updatedAtMillis)
        if (remoteNewer) {
            applyRemoteWithConflictPreserve(remote)
        }
    }

    suspend fun addTask(
        title: String,
        dueDate: LocalDate? = null,
        dueInstant: Instant? = null,
        freq: String? = null,
        body: String = ""
    ): Result<TaskEntity> = withContext(Dispatchers.IO) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return@withContext Result.failure(IllegalArgumentException("请输入事项内容"))

        val dueType = when {
            dueInstant != null -> "datetime"
            dueDate != null -> "date"
            else -> "none"
        }
        val rrule = if (dueInstant != null && !freq.isNullOrBlank()) {
            val up = freq.uppercase()
            if (up.startsWith("FREQ=")) up else "FREQ=$up"
        } else null

        val entity = TaskEntity(
            uid = UUID.randomUUID().toString(),
            summary = trimmed,
            description = body.trim(),
            dueType = dueType,
            dueLocalDateIso = if (dueType == "date") dueDate?.toString() else null,
            dueEpochMillis = if (dueType == "datetime") dueInstant?.toEpochMilli() else null,
            leadMinutes = if (dueType == "datetime") -1 else null,
            rrule = rrule,
            version = 1L,
            baseVersion = 0L,
            dirty = true,
            updatedAtMillis = System.currentTimeMillis(),
            deviceId = prefs.deviceId()
        )
        dao.upsert(entity)
        refreshSideEffects()
        triggerBackgroundSync()
        Result.success(entity)
    }

    suspend fun toggleComplete(uid: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cur = dao.getByUid(uid) ?: return@withContext Result.failure(IllegalStateException("事项不存在"))
        val now = System.currentTimeMillis()
        val nextVer = maxOf(cur.version, cur.baseVersion) + 1L

        val updated = when {
            cur.isCompleted -> cur.copy(
                status = "todo",
                completedEpochMillis = null,
                version = nextVer,
                dirty = true,
                updatedAtMillis = now,
                deviceId = prefs.deviceId()
            )
            !cur.rrule.isNullOrBlank() && cur.dueType == "datetime" && cur.dueEpochMillis != null -> {
                val nextDue = runCatching { TaskEntity.advanceRRuleMillis(cur.dueEpochMillis, cur.rrule, now) }
                    .getOrElse { return@withContext Result.failure(it) }
                cur.copy(
                    dueEpochMillis = nextDue,
                    version = nextVer,
                    dirty = true,
                    updatedAtMillis = now,
                    deviceId = prefs.deviceId()
                )
            }
            else -> cur.copy(
                status = "done",
                completedEpochMillis = now,
                version = nextVer,
                dirty = true,
                updatedAtMillis = now,
                deviceId = prefs.deviceId()
            )
        }

        if (!cur.isCompleted) {
            reminders.cancelTaskNotificationsAndAlarms(uid)
            startUndoWindow(cur)
        } else {
            reminders.clearSeenForTask(uid)
        }

        dao.upsert(updated)
        refreshSideEffects()
        triggerBackgroundSync()
        Result.success(Unit)
    }

    suspend fun completeTaskFromBackground(uid: String) {
        toggleComplete(uid)
    }

    suspend fun performUndo(): Result<Unit> = withContext(Dispatchers.IO) {
        val cand = _undoCandidate.value ?: return@withContext Result.success(Unit)
        val latest = dao.getByUid(cand.uid)
        clearUndo()
        val nextVer = (latest?.let { maxOf(it.version, it.baseVersion) } ?: cand.previous.version) + 1L
        val baseVer = latest?.baseVersion ?: cand.previous.baseVersion
        val restored = cand.previous.copy(
            version = nextVer,
            baseVersion = baseVer,
            dirty = true,
            updatedAtMillis = System.currentTimeMillis(),
            deviceId = prefs.deviceId()
        )
        reminders.clearSeenForTask(cand.uid)
        dao.upsert(restored)
        refreshSideEffects()
        triggerBackgroundSync()
        Result.success(Unit)
    }

    fun clearUndo() {
        undoTimerJob?.cancel()
        undoTimerJob = null
        _undoCandidate.value = null
    }

    suspend fun editTask(
        uid: String,
        title: String,
        body: String,
        delta: TaskEditDelta
    ): Result<TaskEntity> = withContext(Dispatchers.IO) {
        val cur = dao.getByUid(uid) ?: return@withContext Result.failure(IllegalStateException("事项不存在"))
        var nextDueType = cur.dueType
        var nextDueDate = cur.dueLocalDateIso
        var nextDueMillis = cur.dueEpochMillis
        var nextLead = cur.leadMinutes
        var nextRRule = if (delta.rruleChanged) delta.rrule else cur.rrule

        when (val d = delta.due) {
            DueEdit.Unchanged -> Unit
            DueEdit.Clear -> {
                if (!nextRRule.isNullOrBlank()) return@withContext Result.failure(IllegalArgumentException("重复任务需保留具体时间"))
                nextDueType = "none"
                nextDueDate = null
                nextDueMillis = null
                nextLead = null
            }
            is DueEdit.DateOnly -> {
                if (!nextRRule.isNullOrBlank()) return@withContext Result.failure(IllegalArgumentException("重复任务需保留具体时间"))
                nextDueType = "date"
                nextDueDate = d.date.toString()
                nextDueMillis = null
                nextLead = null
            }
            is DueEdit.DateTime -> {
                val wasTimed = nextDueType == "datetime"
                nextDueType = "datetime"
                nextDueDate = null
                nextDueMillis = d.instant.toEpochMilli()
                if (!wasTimed && delta.lead == LeadEdit.Unchanged) nextLead = -1
            }
        }

        if (!nextRRule.isNullOrBlank() && nextDueType != "datetime") {
            return@withContext Result.failure(IllegalArgumentException("重复任务需要具体时间"))
        }

        when (val l = delta.lead) {
            LeadEdit.Unchanged -> Unit
            LeadEdit.Disabled -> nextLead = null
            LeadEdit.Default -> nextLead = if (nextDueType == "datetime") -1 else null
            is LeadEdit.Minutes -> {
                if (nextDueType != "datetime") return@withContext Result.failure(IllegalArgumentException("请先设置具体时间"))
                nextLead = l.minutes.coerceAtLeast(0)
            }
        }

        val updated = cur.copy(
            summary = title.ifBlank { cur.summary.ifBlank { "未命名事项" } },
            description = body,
            dueType = nextDueType,
            dueLocalDateIso = nextDueDate,
            dueEpochMillis = nextDueMillis,
            priority = delta.priority ?: cur.priority,
            pinned = delta.pinned ?: cur.pinned,
            leadMinutes = nextLead,
            rrule = nextRRule,
            version = maxOf(cur.version, cur.baseVersion) + 1L,
            dirty = true,
            updatedAtMillis = System.currentTimeMillis(),
            deviceId = prefs.deviceId()
        )

        if (_undoCandidate.value?.uid == uid) clearUndo()
        reminders.clearSeenForTask(uid)
        dao.upsert(updated)
        refreshSideEffects()
        triggerBackgroundSync()
        Result.success(updated)
    }

    suspend fun togglePin(uid: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cur = dao.getByUid(uid) ?: return@withContext Result.failure(IllegalStateException("事项不存在"))
        val now = System.currentTimeMillis()
        val updated = cur.copy(
            pinned = !cur.pinned,
            version = maxOf(cur.version, cur.baseVersion) + 1L,
            dirty = true,
            updatedAtMillis = now,
            deviceId = prefs.deviceId()
        )
        dao.upsert(updated)
        refreshSideEffects()
        triggerBackgroundSync()
        Result.success(Unit)
    }

    suspend fun deleteTask(uid: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cur = dao.getByUid(uid) ?: return@withContext Result.success(Unit)
        reminders.cancelTaskNotificationsAndAlarms(uid)
        startUndoWindow(cur, label = "已删除")
        val now = System.currentTimeMillis()
        dao.upsert(
            cur.copy(
                deletedEpochMillis = now,
                version = maxOf(cur.version, cur.baseVersion) + 1L,
                dirty = true,
                updatedAtMillis = now,
                deviceId = prefs.deviceId()
            )
        )
        refreshSideEffects()
        triggerBackgroundSync()
        Result.success(Unit)
    }

    suspend fun restoreTask(uid: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cur = dao.getByUid(uid) ?: return@withContext Result.success(Unit)
        val now = System.currentTimeMillis()
        dao.upsert(
            cur.copy(
                deletedEpochMillis = null,
                version = maxOf(cur.version, cur.baseVersion) + 1L,
                dirty = true,
                updatedAtMillis = now,
                deviceId = prefs.deviceId()
            )
        )
        refreshSideEffects()
        triggerBackgroundSync()
        _feedback.value = "已恢复事项并同步"
        Result.success(Unit)
    }

    suspend fun exportJsonString(): String = withContext(Dispatchers.IO) {
        val active = dao.getAllActive()
        val arr = JSONArray()
        for (t in active) {
            arr.put(t.toPayloadJson())
        }
        JSONObject().apply {
            put("format", "daylist-bay-backup-v2")
            put("exported_at", Instant.now().toString())
            put("count", active.size)
            put("items", arr)
        }.toString(2)
    }

    suspend fun importJsonString(raw: String): Result<Pair<Int, Int>> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = raw.trim()
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).getJSONArray("items")
            }
            var added = 0
            var updated = 0
            val now = System.currentTimeMillis()
            val dev = prefs.deviceId()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                if (id.isEmpty()) continue
                val local = dao.getByUid(id)
                val base = if (local == null) 0L else local.baseVersion
                val nextVer = if (local == null) 1L else maxOf(local.version, local.baseVersion) + 1L
                val parsed = TaskEntity.fromPayloadJson(
                    obj,
                    version = nextVer,
                    baseVersion = base,
                    dirty = true
                ).copy(
                    deletedEpochMillis = null,
                    updatedAtMillis = now,
                    deviceId = dev
                )
                dao.upsert(parsed)
                if (local == null) added++ else updated++
            }
            refreshSideEffects()
            triggerBackgroundSync()
            _feedback.value = "导入完成：新增 $added 条，更新 $updated 条"
            added to updated
        }
    }

    suspend fun exportIcsString(): String = withContext(Dispatchers.IO) {
        fun esc(s: String): String = s
            .replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,")
            .replace("\r\n", "\\n")
            .replace("\n", "\\n")

        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .withZone(java.time.ZoneOffset.UTC)
        val stamp = fmt.format(Instant.now())
        val sb = StringBuilder()
        sb.append("BEGIN:VCALENDAR\r\n")
        sb.append("VERSION:2.0\r\n")
        sb.append("PRODID:-//DayList Bay//v2.1//CN\r\n")
        sb.append("CALSCALE:GREGORIAN\r\n")
        for (t in dao.getAllActive()) {
            sb.append("BEGIN:VTODO\r\n")
            sb.append("UID:${esc(t.uid)}\r\n")
            sb.append("DTSTAMP:$stamp\r\n")
            sb.append("SUMMARY:${esc(t.summary)}\r\n")
            if (t.description.isNotEmpty()) sb.append("DESCRIPTION:${esc(t.description)}\r\n")
            sb.append(if (t.isCompleted) "STATUS:COMPLETED\r\n" else "STATUS:NEEDS-ACTION\r\n")
            t.completedEpochMillis?.let { sb.append("COMPLETED:${fmt.format(Instant.ofEpochMilli(it))}\r\n") }
            if (t.dueType == "date" && !t.dueLocalDateIso.isNullOrBlank()) {
                sb.append("DUE;VALUE=DATE:${t.dueLocalDateIso.replace("-", "")}\r\n")
            } else if (t.dueType == "datetime" && t.dueEpochMillis != null) {
                sb.append("DUE:${fmt.format(Instant.ofEpochMilli(t.dueEpochMillis))}\r\n")
            }
            if (t.priority != 0) sb.append("PRIORITY:${t.priority}\r\n")
            if (t.pinned) sb.append("X-DAYLIST-PIN:1\r\n")
            t.leadMinutes?.let { sb.append("X-DAYLIST-LEAD:$it\r\n") }
            t.rrule?.takeIf { it.isNotBlank() }?.let { sb.append("RRULE:$it\r\n") }
            sb.append("END:VTODO\r\n")
        }
        sb.append("END:VCALENDAR\r\n")
        sb.toString()
    }

    suspend fun refreshSideEffects() = withContext(Dispatchers.IO) {
        val all = dao.getAllActive()
        val settings = prefs.getSettings()
        runCatching { onTasksChanged() }
        reminders.rescheduleAll(all, settings)
    }

    private fun triggerBackgroundSync() {
        if (prefs.readSyncConfig().isCloudActive) {
            scope.launch { syncNow() }
        }
    }

    private fun startUndoWindow(previous: TaskEntity, label: String = "已完成") {
        undoTimerJob?.cancel()
        _undoCandidate.value = UndoCandidate(uid = previous.uid, previous = previous, label = label)
        undoTimerJob = scope.launch {
            delay(6500L)
            _undoCandidate.value = null
        }
    }
}
