package com.daylist.bay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.daylist.bay.ui.MainViewModel
import com.daylist.bay.ui.components.TimedAddDialog
import com.daylist.bay.ui.screens.MainScreen
import com.daylist.bay.ui.screens.SettingsSheet
import com.daylist.bay.ui.screens.SharedTextSheet
import com.daylist.bay.ui.screens.SyncConnectSheet
import com.daylist.bay.ui.screens.TaskDetailSheet
import com.daylist.bay.ui.screens.TrashSheet
import com.daylist.bay.ui.theme.DayListBayTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val requestNotifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    private val exportJsonLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            runCatching {
                val payload = viewModel.exportJson()
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                }
            }.onSuccess {
                Toast.makeText(this@MainActivity, "已导出 JSON 备份", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this@MainActivity, "导出失败：${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val exportIcsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/calendar")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            runCatching {
                val payload = viewModel.exportIcs()
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                }
            }.onSuccess {
                Toast.makeText(this@MainActivity, "已导出通用日历 (.ics)", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this@MainActivity, "导出失败：${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val importJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val res = runCatching {
                val raw = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                }
                viewModel.importJson(raw).getOrThrow()
            }
            res.onSuccess { (added, updated) ->
                Toast.makeText(this@MainActivity, "导入成功：新增 $added 条，更新 $updated 条", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this@MainActivity, "导入失败：${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )

        handleLaunchIntent(intent)
        maybeRequestNotificationsOnce()

        setContent {
            DayListBayTheme {
                val state by viewModel.uiState.collectAsState()
                val allTasks by viewModel.allTasks.collectAsState()
                val deletedTasks by viewModel.deletedTasks.collectAsState()

                MainScreen(
                    state = state,
                    onRefresh = viewModel::syncNow,
                    onToggleSearch = viewModel::toggleSearch,
                    onSearchQueryChange = viewModel::setSearchQuery,
                    onSearchFilterChange = viewModel::setSearchFilter,
                    onOpenSync = viewModel::openSyncSheet,
                    onOpenSettings = viewModel::openSettings,
                    onToggleComplete = viewModel::toggleComplete,
                    onOpenDetail = viewModel::openTaskDetail,
                    onToggleHistory = viewModel::toggleHistory,
                    onUndo = viewModel::undoLastComplete,
                    onQuickInputChange = viewModel::onQuickInputChange,
                    onIgnoreRecognizedDate = viewModel::ignoreRecognizedDate,
                    onOpenTimedAdd = viewModel::openTimedAdd,
                    onSubmitQuickAdd = viewModel::submitQuickAdd,
                    onDismissFeedback = viewModel::dismissFeedback
                )

                val detailTask = state.selectedTaskUid?.let { uid ->
                    allTasks.firstOrNull { it.uid == uid }
                }
                if (detailTask != null) {
                    TaskDetailSheet(
                        task = detailTask,
                        defaultLeadMinutes = state.settings.defaultLeadMinutes,
                        onSave = viewModel::saveTaskDetail,
                        onDelete = viewModel::deleteTask,
                        onDismiss = viewModel::closeTaskDetail
                    )
                }

                if (state.showTimedAddSheet) {
                    TimedAddDialog(
                        initialText = state.quickInput,
                        initialRecognized = state.recognizedDate,
                        onDismiss = viewModel::closeTimedAdd,
                        onConfirm = viewModel::addTimedTask
                    )
                }

                state.sharedDraft?.let { draft ->
                    SharedTextSheet(
                        draft = draft,
                        onConfirm = viewModel::confirmSharedDraft,
                        onDismiss = viewModel::dismissSharedDraft
                    )
                }

                if (state.showTrashSheet) {
                    TrashSheet(
                        deletedTasks = deletedTasks,
                        onRestore = viewModel::restoreTask,
                        onDismiss = viewModel::closeTrashSheet
                    )
                }

                if (state.showSettingsSheet) {
                    SettingsSheet(
                        settings = state.settings,
                        deletedCount = state.deletedCount,
                        onUpdate = viewModel::updateSettings,
                        onRequestNotificationPermission = ::requestNotificationPermission,
                        onOpenTrash = {
                            viewModel.closeSettings()
                            viewModel.openTrashSheet()
                        },
                        onExportJson = {
                            exportJsonLauncher.launch("DayListBay-backup-${LocalDate.now()}.json")
                        },
                        onExportIcs = {
                            exportIcsLauncher.launch("DayListBay-${LocalDate.now()}.ics")
                        },
                        onImportJson = {
                            importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                        onDismiss = viewModel::closeSettings
                    )
                }

                if (state.showSyncSheet) {
                    SyncConnectSheet(
                        initialConfig = viewModel.readSyncConfig(),
                        onPairByQr = viewModel::pairByQr,
                        onRegisterRelay = viewModel::registerRelay,
                        onLoginRelay = viewModel::loginRelay,
                        onSaveWebDav = viewModel::saveWebDav,
                        onSwitchOffline = viewModel::switchOffline,
                        onListDevices = viewModel::listDevices,
                        onRevokeDevice = viewModel::revokeDevice,
                        onDismiss = viewModel::closeSyncSheet
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.setForegroundActive(true)
    }

    override fun onStop() {
        viewModel.setForegroundActive(false)
        super.onStop()
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                viewModel.receiveSharedText(shared)
                intent.removeExtra(Intent.EXTRA_TEXT)
                return
            }
        }
        val openUid = intent.getStringExtra(EXTRA_OPEN_TASK_UID)
        if (!openUid.isNullOrBlank()) {
            viewModel.openTaskDetail(openUid)
            intent.removeExtra(EXTRA_OPEN_TASK_UID)
            return
        }
        if (intent.getBooleanExtra(EXTRA_FOCUS_QUICK_ADD, false)) {
            viewModel.triggerQuickAddFocus()
            intent.removeExtra(EXTRA_FOCUS_QUICK_ADD)
        }
    }

    private fun maybeRequestNotificationsOnce() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val prefs = getSharedPreferences("daylist_ui_once", MODE_PRIVATE)
            if (!prefs.getBoolean("asked_notif", false)) {
                prefs.edit().putBoolean("asked_notif", true).apply()
                requestNotificationPermission()
            }
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) requestNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    companion object {
        const val EXTRA_OPEN_TASK_UID = "com.daylist.bay.EXTRA_OPEN_TASK_UID"
        const val EXTRA_FOCUS_QUICK_ADD = "com.daylist.bay.EXTRA_FOCUS_QUICK_ADD"
    }
}
