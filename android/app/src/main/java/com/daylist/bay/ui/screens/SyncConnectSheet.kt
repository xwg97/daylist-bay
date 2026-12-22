package com.daylist.bay.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daylist.bay.data.prefs.SyncConfig
import com.daylist.bay.data.sync.DevicesResponse
import com.daylist.bay.ui.components.BayPillButton
import com.daylist.bay.ui.theme.BayColors
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Clean 3-mode sync & 1-second QR pairing sheet (zero CalDAV URLs!):
 * 1. Offline Local-First
 * 2. DayList Go E2EE Realtime Sync (+ QR scan pairing)
 * 3. Jianguoyun / Nextcloud / Generic WebDAV E2EE
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncConnectSheet(
    initialConfig: SyncConfig,
    onPairByQr: suspend (String) -> Result<Unit>,
    onRegisterRelay: suspend (url: String, user: String, pass: String) -> Result<Unit>,
    onLoginRelay: suspend (url: String, user: String, pass: String) -> Result<Unit>,
    onSaveWebDav: suspend (url: String, user: String, pass: String, passphrase: String) -> Result<Unit>,
    onSwitchOffline: suspend () -> Result<Unit>,
    onListDevices: suspend () -> Result<DevicesResponse>,
    onRevokeDevice: suspend (String) -> Result<Unit>,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var selectedTab by remember {
        mutableIntStateOf(
            when (initialConfig.mode) {
                SyncConfig.MODE_RELAY -> 1
                SyncConfig.MODE_WEBDAV -> 2
                else -> 0
            }
        )
    }

    var relayUrl by remember { mutableStateOf(initialConfig.serverUrl) }
    var relayUser by remember { mutableStateOf(initialConfig.username) }
    var relayPass by remember { mutableStateOf("") }
    var showRelayPass by remember { mutableStateOf(false) }

    var davPresetIdx by remember { mutableIntStateOf(0) }
    var davPresetOpen by remember { mutableStateOf(false) }
    var davUrl by remember {
        mutableStateOf(initialConfig.webdavUrl.ifBlank { "https://dav.jianguoyun.com/dav/DayListBay/" })
    }
    var davUser by remember { mutableStateOf(initialConfig.webdavUser) }
    var davPass by remember { mutableStateOf(initialConfig.webdavPass) }
    var davSecret by remember { mutableStateOf("") }
    var showDavPass by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var showDevices by remember { mutableStateOf(false) }
    var devicesState by remember { mutableStateOf<DevicesResponse?>(null) }
    var devicesLoading by remember { mutableStateOf(false) }
    val seenFmt = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm") }

    val qrLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val raw = result.contents ?: return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            statusText = "正在安全交换配对密钥…"
            statusError = false
            val res = onPairByQr(raw)
            busy = false
            res.onSuccess {
                onDismiss()
            }.onFailure { err ->
                statusError = true
                statusText = err.message ?: "扫码配对失败"
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BayColors.Bg,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "多端同步（端到端加密）",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = BayColors.Ink
            )

            // Prominent 1-tap QR Pairing Card (zero manual typing!)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = BayColors.ChipBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = !busy) {
                        val opts = ScanOptions().apply {
                            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            setPrompt("对准电脑端「日笺」生成的配对二维码")
                            setBeepEnabled(false)
                            setOrientationLocked(true)
                        }
                        qrLauncher.launch(opts)
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(BayColors.Accent),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.QrCodeScanner,
                            contentDescription = "扫码配对",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "扫码 1 秒配对（推荐）",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = BayColors.Ink
                        )
                        Text(
                            text = "扫描电脑端二维码，自动导入加密密钥并开启实时同步",
                            fontSize = 12.sp,
                            color = BayColors.Muted
                        )
                    }
                }
            }

            // 3 clean sync mode tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("本机离线", "日笺实时同步", "坚果云 / 网盘").forEachIndexed { i, title ->
                    BayPillButton(
                        text = title,
                        selected = selectedTab == i,
                        modifier = Modifier.weight(1f),
                        horizontalPadding = 4,
                        onClick = { selectedTab = i }
                    )
                }
            }

            when (selectedTab) {
                0 -> {
                    Text(
                        text = "所有待办 100% 存储在手机本地数据库，完全离线可用，不上传任何服务器。",
                        fontSize = 13.sp,
                        color = BayColors.Muted,
                        lineHeight = 19.sp
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                busy = true
                                onSwitchOffline()
                                busy = false
                                onDismiss()
                            }
                        },
                        enabled = !busy,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BayColors.Accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Text("使用纯本机离线模式", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                1 -> {
                    OutlinedTextField(
                        value = relayUrl,
                        onValueChange = { relayUrl = it },
                        label = { Text("日笺同步服务地址") },
                        placeholder = { Text("https://sync.example.com") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = relayUser,
                        onValueChange = { relayUser = it },
                        label = { Text("同步账号") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = relayPass,
                        onValueChange = { relayPass = it },
                        label = { Text("端到端加密同步口令") },
                        singleLine = true,
                        visualTransformation = if (showRelayPass) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showRelayPass = !showRelayPass }) {
                                Icon(
                                    if (showRelayPass) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = null,
                                    tint = BayColors.Muted
                                )
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "任务在离开手机前会用你的口令本地 AES-256 加密，服务器仅做盲中继与 WebSocket 秒级通知，无法查看明文。",
                        fontSize = 12.sp,
                        color = BayColors.Muted,
                        lineHeight = 17.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    statusText = null
                                    val res = onRegisterRelay(relayUrl, relayUser, relayPass)
                                    busy = false
                                    res.onSuccess { onDismiss() }.onFailure {
                                        statusError = true
                                        statusText = it.message ?: "注册失败"
                                    }
                                }
                            },
                            enabled = !busy && relayUrl.isNotBlank() && relayUser.isNotBlank() && relayPass.length >= 6,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BayColors.ChipBg,
                                contentColor = Color(0xFF215B69)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                        ) {
                            Text("注册新账号", fontSize = 14.sp)
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    statusText = null
                                    val res = onLoginRelay(relayUrl, relayUser, relayPass)
                                    busy = false
                                    res.onSuccess { onDismiss() }.onFailure {
                                        statusError = true
                                        statusText = it.message ?: "登录失败"
                                    }
                                }
                            },
                            enabled = !busy && relayUrl.isNotBlank() && relayUser.isNotBlank() && relayPass.length >= 6,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BayColors.Accent),
                            modifier = Modifier
                                .weight(1.2f)
                                .height(44.dp)
                        ) {
                            Text(if (busy) "连接中…" else "登录并实时同步", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    if (initialConfig.isRelayReady) {
                        BayPillButton(
                            text = if (showDevices) "收起已连接设备" else "已连接设备管理",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                showDevices = !showDevices
                                if (showDevices) {
                                    scope.launch {
                                        devicesLoading = true
                                        onListDevices().onSuccess { devicesState = it }.onFailure {
                                            statusError = true
                                            statusText = it.message ?: "获取设备列表失败"
                                        }
                                        devicesLoading = false
                                    }
                                }
                            }
                        )
                        if (showDevices) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFF3F8FA),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val devData = devicesState
                                    if (devicesLoading && devData == null) {
                                        Text("正在加载设备…", fontSize = 12.sp, color = BayColors.Muted)
                                    } else if (devData != null) {
                                        Text(
                                            text = "共 ${devData.devices.size} 台已配对设备（移除后立即吊销令牌）",
                                            fontSize = 12.sp,
                                            color = BayColors.Muted
                                        )
                                        devData.devices.forEach { d ->
                                            val isCur = d.deviceId == devData.currentDeviceId
                                            val seenStr = if (d.lastSeenAt > 0) {
                                                Instant.ofEpochMilli(d.lastSeenAt).atZone(ZoneId.systemDefault()).format(seenFmt)
                                            } else "未知"
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = d.deviceName + if (isCur) "（本机）" else "",
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = if (isCur) BayColors.Accent else BayColors.Ink
                                                    )
                                                    Text("最近活跃：$seenStr", fontSize = 11.sp, color = BayColors.Muted)
                                                }
                                                if (!isCur) {
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(7.dp))
                                                            .background(Color(0xFFFDEBE6))
                                                            .clickable {
                                                                scope.launch {
                                                                    onRevokeDevice(d.deviceId).onSuccess {
                                                                        onListDevices().onSuccess { devicesState = it }
                                                                        statusError = false
                                                                        statusText = "已移除设备：${d.deviceName}"
                                                                    }.onFailure {
                                                                        statusError = true
                                                                        statusText = it.message ?: "移除失败"
                                                                    }
                                                                }
                                                            }
                                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                                    ) {
                                                        Text("移除", fontSize = 12.sp, color = BayColors.Hot, fontWeight = FontWeight.Medium)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    val presets = listOf("坚果云（国内免服务器推荐）", "Nextcloud", "自定义 WebDAV")
                    Box {
                        BayPillButton(
                            text = "预设：${presets[davPresetIdx]}  ▾",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { davPresetOpen = true }
                        )
                        DropdownMenu(
                            expanded = davPresetOpen,
                            onDismissRequest = { davPresetOpen = false },
                            modifier = Modifier.background(BayColors.Bg)
                        ) {
                            presets.forEachIndexed { idx, label ->
                                DropdownMenuItem(
                                    text = { Text(label, color = BayColors.Ink) },
                                    onClick = {
                                        davPresetIdx = idx
                                        davPresetOpen = false
                                        if (idx == 0) davUrl = "https://dav.jianguoyun.com/dav/DayListBay/"
                                    }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = davUrl,
                        onValueChange = { davUrl = it },
                        label = { Text("WebDAV 目录地址") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = davUser,
                        onValueChange = { davUser = it },
                        label = { Text("网盘账号 / 邮箱") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = davPass,
                        onValueChange = { davPass = it },
                        label = { Text("WebDAV 应用专用密码") },
                        singleLine = true,
                        visualTransformation = if (showDavPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showDavPass = !showDavPass }) {
                                Icon(
                                    if (showDavPass) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = null,
                                    tint = BayColors.Muted
                                )
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = davSecret,
                        onValueChange = { davSecret = it },
                        label = { Text("本地端到端加密口令（多端一致）") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                busy = true
                                statusText = null
                                val res = onSaveWebDav(davUrl, davUser, davPass, davSecret)
                                busy = false
                                res.onSuccess { onDismiss() }.onFailure {
                                    statusError = true
                                    statusText = it.message ?: "WebDAV 连接失败"
                                }
                            }
                        },
                        enabled = !busy && davUrl.isNotBlank() && davUser.isNotBlank() && davPass.isNotBlank() && davSecret.length >= 6,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BayColors.Accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Text(if (busy) "验证同步中…" else "启用加密网盘同步", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (!statusText.isNullOrBlank()) {
                Text(
                    text = statusText!!,
                    fontSize = 13.sp,
                    color = if (statusError) BayColors.Hot else BayColors.StatusOk,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = BayColors.Accent,
    unfocusedBorderColor = BayColors.Border,
    focusedContainerColor = Color.White,
    unfocusedContainerColor = Color.White
)
