package com.daylist.bay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.daylist.bay.ui.MainViewModel
import com.daylist.bay.ui.components.TimedAddDialog
import com.daylist.bay.ui.screens.MainScreen
import com.daylist.bay.ui.screens.SettingsSheet
import com.daylist.bay.ui.screens.SyncConnectSheet
import com.daylist.bay.ui.screens.TaskDetailSheet
import com.daylist.bay.ui.theme.DayListBayTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val requestNotifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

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

                MainScreen(
                    state = state,
                    onRefresh = viewModel::syncNow,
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

                if (state.showSettingsSheet) {
                    SettingsSheet(
                        settings = state.settings,
                        onUpdate = viewModel::updateSettings,
                        onRequestNotificationPermission = ::requestNotificationPermission,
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
