package com.naverland.tracker.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.naverland.tracker.util.AlertSettings
import kotlin.math.roundToLong
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.naverland.tracker.data.backup.AutoBackupState
import com.naverland.tracker.data.backup.BackupFormat
import com.naverland.tracker.data.backup.BackupSummary
import com.naverland.tracker.data.local.entity.SyncLogEntity
import com.naverland.tracker.ui.theme.NaverGreen
import com.naverland.tracker.ui.viewmodel.MainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SyncSettingsScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit
) {
    val settings by viewModel.syncSettings.collectAsState()
    val syncLogs by viewModel.syncLogs.collectAsState()
    val isSyncing by viewModel.isSyncing.collectAsState()
    val alertSettings by viewModel.alertSettings.collectAsState()
    val backupState by viewModel.backupState.collectAsState()
    val autoBackupState by viewModel.autoBackupState.collectAsState()

    // 백업 파일의 위치는 시스템 저장·열기 창에서 고릅니다. 거기서 Google Drive 를 고르면 드라이브에 저장됩니다.
    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BackupFormat.MIME_TYPE)
    ) { uri -> if (uri != null) viewModel.exportBackup(uri) }
    // 저장 위치에 따라 파일 종류가 다르게 표시되므로 종류로 거르지 않고, 고른 뒤에 내용을 확인합니다.
    val backupRestoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) viewModel.readBackupForRestore(uri) }

    backupState.pendingRestore?.let { summary ->
        RestoreConfirmDialog(
            summary = summary,
            onConfirm = { viewModel.confirmRestore() },
            onDismiss = { viewModel.cancelRestore() }
        )
    }

    var tempHour by remember(settings.syncHour) { mutableIntStateOf(settings.syncHour) }
    var tempMinute by remember(settings.syncMinute) { mutableIntStateOf(settings.syncMinute) }

    val nextRunDateFormat = remember { SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.KOREA) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "자동 동기화 설정",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "뒤로가기",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. 자동 동기화 설정 스위치
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "자동 동기화",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "매일 정해진 시각에 관심 단지의 매물 현황을 자동으로 수집합니다.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        SettingSwitchRow(
                            title = "매일 자동 동기화",
                            subtitle = if (settings.lastScheduledNextRunMillis > 0L && settings.autoSyncEnabled) {
                                "다음 실행: ${nextRunDateFormat.format(Date(settings.lastScheduledNextRunMillis))}"
                            } else {
                                "꺼짐"
                            },
                            checked = settings.autoSyncEnabled,
                            onCheckedChange = { viewModel.setAutoSyncEnabled(it) }
                        )

                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)

                        SettingSwitchRow(
                            title = "Wi-Fi에서만 동기화",
                            subtitle = "모바일 데이터를 아끼려면 켜세요.",
                            checked = settings.wifiOnly,
                            onCheckedChange = { viewModel.setWifiOnly(it) }
                        )

                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)

                        SettingSwitchRow(
                            title = "동기화 완료 알림",
                            subtitle = "동기화가 끝나면 단지별 매물 수 요약을 알려줍니다.",
                            checked = settings.notifyOnSyncComplete,
                            onCheckedChange = { viewModel.setNotifyOnComplete(it) }
                        )
                    }
                }
            }

            // 자동 동기화가 제때 실행되기 위한 시스템 설정 안내
            if (settings.autoSyncEnabled) {
                item {
                    SchedulingHealthCard(
                        canScheduleExactAlarms = { viewModel.canScheduleExactAlarms() },
                        onSystemSettingsMayHaveChanged = { viewModel.reapplySchedule() }
                    )
                }
            }

            // 2. 매일 자동 Sync 시각 지정
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "동기화 시각",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        // 빠른 프리셋 칩
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val presets = listOf(7 to 0, 8 to 30, 9 to 0, 12 to 0, 18 to 0, 21 to 0)
                            presets.forEach { (h, m) ->
                                val label = String.format("%02d:%02d", h, m)
                                FilterChip(
                                    selected = tempHour == h && tempMinute == m,
                                    onClick = {
                                        tempHour = h
                                        tempMinute = m
                                        viewModel.setSyncTime(h, m)
                                    },
                                    label = { Text(label) }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // 시/분 미세 조정 컨트롤
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TimeStepperControl(
                                label = "시",
                                value = tempHour,
                                onDecrement = { tempHour = (tempHour + 23) % 24 },
                                onIncrement = { tempHour = (tempHour + 1) % 24 }
                            )
                            Text(
                                text = ":",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold
                            )
                            TimeStepperControl(
                                label = "분",
                                value = tempMinute,
                                onDecrement = { tempMinute = (tempMinute + 55) % 60 },
                                onIncrement = { tempMinute = (tempMinute + 5) % 60 }
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { viewModel.setSyncTime(tempHour, tempMinute) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors()
                            ) {
                                Text(String.format("%02d:%02d 저장", tempHour, tempMinute))
                            }
                            OutlinedButton(
                                onClick = { viewModel.syncAllComplexesNow() },
                                enabled = !isSyncing,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (isSyncing) "동기화 중..." else "지금 동기화")
                            }
                        }
                    }
                }
            }

            // 변동 알림 조건
            item {
                ListingAlertCard(
                    settings = alertSettings,
                    onChange = { viewModel.updateAlertSettings(it) }
                )
            }

            // 공공데이터포털 국토교통부 실거래 상세 API 인증키 (등기일 · 동 · 거래유형 · 해제여부 연동)
            item {
                MolitApiKeyCard(
                    hasKey = settings.hasMolitApiKey,
                    maskedKey = settings.maskedMolitApiKey,
                    initialKey = remember(settings.hasMolitApiKey, settings.maskedMolitApiKey) {
                        viewModel.getMolitApiKey()
                    },
                    onSaveKey = { viewModel.saveMolitApiKey(it) }
                )
            }

            // 기록 백업 · 복원
            item {
                BackupCard(
                    state = backupState,
                    autoBackup = autoBackupState,
                    onExport = { backupExportLauncher.launch(viewModel.suggestedBackupFileName()) },
                    onRestore = { backupRestoreLauncher.launch(arrayOf("*/*")) }
                )
            }

            // 3. 동기화 실행 로그 히스토리
            item {
                Text(
                    text = "동기화 기록 ${syncLogs.size}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            if (syncLogs.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Text(
                            text = "아직 기록된 동기화 로그가 없습니다.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp)
                        )
                    }
                }
            } else {
                items(syncLogs, key = { it.id }) { log ->
                    SyncLogItemCard(log)
                }
            }
        }
    }
}

/**
 * 자동 동기화 때 어떤 변동을 알림으로 받을지 정합니다.
 * (수동 동기화는 화면에서 바로 확인하므로 알림을 보내지 않습니다.)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListingAlertCard(
    settings: AlertSettings,
    onChange: (AlertSettings) -> Unit
) {
    // 상한가는 억 단위로 입력받아 만원 단위로 저장
    var maxPriceText by remember {
        mutableStateOf(
            if (settings.maxDealPriceManwon > 0L) {
                (settings.maxDealPriceManwon / 10_000.0).toBigDecimal().stripTrailingZeros().toPlainString()
            } else ""
        )
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "변동 알림",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "자동 동기화에서 조건에 맞는 변동이 발견되면 단지별로 알려줍니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))

            SettingSwitchRow(
                title = "신규 매물",
                subtitle = "새로 나온 세대가 있을 때",
                checked = settings.notifyNewListing,
                onCheckedChange = { onChange(settings.copy(notifyNewListing = it)) }
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            SettingSwitchRow(
                title = "호가 인하",
                subtitle = "기존 매물의 호가가 내려갔을 때",
                checked = settings.notifyPriceDown,
                onCheckedChange = { onChange(settings.copy(notifyPriceDown = it)) }
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            SettingSwitchRow(
                title = "노출 종료",
                subtitle = "매물이 목록에서 사라졌을 때 (거래 완료 또는 철회)",
                checked = settings.notifyRemoved,
                onCheckedChange = { onChange(settings.copy(notifyRemoved = it)) }
            )

            if (settings.isAnyEnabled) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)

                Text(
                    text = "알림 받을 거래유형",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.tradeTypes.isEmpty(),
                        onClick = { onChange(settings.copy(tradeTypes = emptySet())) },
                        label = { Text("전체") }
                    )
                    listOf("A1" to "매매", "B1" to "전세", "B2" to "월세").forEach { (code, label) ->
                        FilterChip(
                            selected = code in settings.tradeTypes,
                            onClick = {
                                val next = if (code in settings.tradeTypes) {
                                    settings.tradeTypes - code
                                } else {
                                    settings.tradeTypes + code
                                }
                                onChange(settings.copy(tradeTypes = next))
                            },
                            label = { Text(label) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = maxPriceText,
                    onValueChange = { input ->
                        val cleaned = input.filter { it.isDigit() || it == '.' }.take(8)
                        maxPriceText = cleaned
                        val eok = cleaned.toDoubleOrNull()
                        onChange(
                            settings.copy(
                                maxDealPriceManwon = if (eok != null && eok > 0.0) (eok * 10_000).roundToLong() else 0L
                            )
                        )
                    },
                    label = { Text("매매 호가 상한 (억)") },
                    supportingText = { Text("이 금액 이하의 매매 매물만 알립니다. 비우면 제한 없음. 예: 12.5") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/**
 * 기록 전체를 파일 하나로 내보내고, 그 파일에서 다시 불러옵니다.
 * 아래쪽에는 휴대폰 자동 백업(구글 백업)에 실리는 사본의 상태를 보여줍니다.
 */
@Composable
private fun BackupCard(
    state: MainViewModel.BackupUiState,
    autoBackup: AutoBackupState,
    onExport: () -> Unit,
    onRestore: () -> Unit
) {
    val copyTimeFormat = remember { SimpleDateFormat("MM.dd HH:mm", Locale.KOREA) }
    val busy = state.running != null

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "기록 백업",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "관심 단지와 누적 기록은 물론, 단지 비교 화면에 추가한 단지·평형·시세 데이터까지 파일 하나로 저장합니다. " +
                    "저장 위치로 Google Drive를 고르면 드라이브에 올라갑니다. (알림·자동 동기화 시각 설정은 제외)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onExport,
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("백업 파일 만들기")
                }
                OutlinedButton(
                    onClick = onRestore,
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("백업에서 복원")
                }
            }

            val progressText = when (state.running) {
                MainViewModel.BackupTask.EXPORTING -> "백업 파일을 만드는 중…"
                MainViewModel.BackupTask.READING -> "백업 파일을 확인하는 중…"
                MainViewModel.BackupTask.RESTORING -> "백업에서 복원하는 중…"
                null -> null
            }
            val resultText = progressText ?: state.message
            if (resultText != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = resultText,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (state.isError && !busy) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            Text(
                text = "휴대폰 자동 백업",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = when {
                    autoBackup.tooLarge ->
                        "기록이 커져 자동 백업 한도(25MB)에 넣지 못했습니다. 백업 파일을 직접 만들어 보관하세요."
                    autoBackup.copyExists ->
                        "백업용 사본 ${copyTimeFormat.format(Date(autoBackup.updatedAtMillis))} 갱신 · " +
                            "${formatFileSize(autoBackup.sizeBytes)}\n" +
                            "휴대폰의 구글 백업이 켜져 있으면, 앱을 다시 설치하거나 휴대폰을 바꿨을 때 " +
                            "이 사본에서 자동으로 복원됩니다."
                    else -> "백업용 사본은 다음 동기화 때 만들어집니다."
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (autoBackup.tooLarge) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.KOREA, "%.1fMB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.KOREA, "%dKB", (bytes + 1023) / 1024)
}

/** 고른 백업의 내용을 보여주고, 현재 기록을 그것으로 바꿀지 확인받습니다. */
@Composable
private fun RestoreConfirmDialog(
    summary: BackupSummary,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("이 백업으로 복원할까요?") },
        text = {
            Column {
                Text(
                    text = summary.describeCounts(),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                // 기간과 단지 이름은 길어질 수 있어 한 줄씩 따로 보여줍니다.
                listOf(summary.describePeriod(), summary.describeNames())
                    .filter { it.isNotEmpty() }
                    .forEach { line ->
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "복원하면 지금 앱에 있는 관심 단지·기록·단지 비교 구성은 모두 지워지고 백업의 내용으로 바뀝니다. " +
                        "되돌릴 수 없습니다.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("복원", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("취소") }
        }
    )
}

/**
 * 자동 동기화가 정해진 시각에 실행되려면 필요한 시스템 설정 두 가지의 상태를 보여주고,
 * 허용되지 않았으면 해당 설정 화면으로 보냅니다.
 */
@Composable
private fun SchedulingHealthCard(
    canScheduleExactAlarms: () -> Boolean,
    onSystemSettingsMayHaveChanged: () -> Unit
) {
    val context = LocalContext.current

    fun isBatteryUnrestricted(): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    var exactAlarmAllowed by remember { mutableStateOf(canScheduleExactAlarms()) }
    var batteryUnrestricted by remember { mutableStateOf(isBatteryUnrestricted()) }

    // 시스템 설정 화면에서 돌아왔을 때 상태를 다시 읽고, 권한이 바뀌었으면 알람을 다시 겁니다.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val nowAllowed = canScheduleExactAlarms()
        if (nowAllowed != exactAlarmAllowed) onSystemSettingsMayHaveChanged()
        exactAlarmAllowed = nowAllowed
        batteryUnrestricted = isBatteryUnrestricted()
    }

    fun open(intent: Intent, fallbackAction: String) {
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(fallbackAction))
            } catch (_: Exception) {
            }
        }
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "제때 실행되기 위한 설정",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(12.dp))

            SystemSettingRow(
                title = "정확한 시각에 실행",
                okText = "허용됨",
                problemText = "허용되지 않아 수십 분까지 늦게 실행될 수 있습니다.",
                isOk = exactAlarmAllowed,
                actionLabel = "허용하기",
                onAction = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        open(
                            Intent(
                                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:${context.packageName}")
                            ),
                            Settings.ACTION_SETTINGS
                        )
                    }
                }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )

            SystemSettingRow(
                title = "배터리 사용 제한 없음",
                okText = "제한 없음",
                problemText = "배터리 최적화 대상이라 절전 중에는 동기화가 미뤄지거나 누락될 수 있습니다. 목록에서 이 앱을 찾아 '최적화 안 함'으로 바꾸세요.",
                isOk = batteryUnrestricted,
                actionLabel = "설정 열기",
                onAction = {
                    open(
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                        Settings.ACTION_SETTINGS
                    )
                }
            )
        }
    }
}

@Composable
private fun SystemSettingRow(
    title: String,
    okText: String,
    problemText: String,
    isOk: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = if (isOk) okText else problemText,
                style = MaterialTheme.typography.labelSmall,
                color = if (isOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
        }
        if (!isOk) {
            Spacer(modifier = Modifier.width(12.dp))
            OutlinedButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun TimeStepperControl(
    label: String,
    value: Int,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDecrement) {
                Icon(Icons.Default.Remove, contentDescription = "감소")
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    text = String.format("%02d", value),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            IconButton(onClick = onIncrement) {
                Icon(Icons.Default.Add, contentDescription = "증가")
            }
        }
    }
}

@Composable
private fun SyncLogItemCard(log: SyncLogEntity) {
    val fmt = remember { SimpleDateFormat("MM.dd HH:mm", Locale.KOREA) }
    val durationSec = ((log.finishedAt - log.startedAt).coerceAtLeast(0L)) / 1000.0

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val triggerLabel = when (log.triggerType) {
                    "MANUAL" -> "수동"
                    "MANUAL_ADD" -> "단지 추가"
                    "INITIAL" -> "최초 실행"
                    else -> "자동"
                }
                val statusLabel = when (log.status) {
                    "SUCCESS" -> "성공"
                    "PARTIAL" -> "일부 실패"
                    "FAILED" -> "실패"
                    else -> log.status
                }
                val (badgeBg, badgeFg) = when (log.status) {
                    "SUCCESS" -> MaterialTheme.colorScheme.primaryContainer to
                        MaterialTheme.colorScheme.onPrimaryContainer
                    "PARTIAL" -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f) to
                        MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f) to
                        MaterialTheme.colorScheme.error
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeBg
                ) {
                    Text(
                        text = "$triggerLabel · $statusLabel",
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeFg,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = "${fmt.format(Date(log.startedAt))} (${String.format(Locale.KOREA, "%.1fs", durationSec)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = log.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MolitApiKeyCard(
    hasKey: Boolean,
    maskedKey: String,
    initialKey: String,
    onSaveKey: (String) -> Unit
) {
    var inputKey by remember(initialKey) { mutableStateOf(initialKey) }
    var showRawKey by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "국토부 실거래 상세 API (등기·동·호수)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (hasKey) NaverGreen.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = if (hasKey) "연동됨" else "미설정",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasKey) NaverGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "공공데이터포털(data.go.kr)의 '국토교통부_아파트 매매 실거래가 상세 자료' 일반 인증키를 등록하면 " +
                    "매매 실거래에 [등기] 완료 여부·등기일·동·공시가격 기반 호수 및 기존 매물 추론 적중 검증을 표시합니다. " +
                    "(Encoding·Decoding 키 모두 자동 인식)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (hasKey && maskedKey.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "등록된 인증키: $maskedKey",
                    style = MaterialTheme.typography.labelSmall,
                    color = NaverGreen,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = inputKey,
                onValueChange = { inputKey = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("공공데이터포털 일반 인증키") },
                placeholder = { Text("Encoding 또는 Decoding 인증키 붙여넣기") },
                singleLine = true,
                visualTransformation = if (showRawKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { showRawKey = !showRawKey }) {
                        Icon(
                            imageVector = if (showRawKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showRawKey) "인증키 숨기기" else "인증키 보기"
                        )
                    }
                }
            )

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val trimmedInput = inputKey.trim()
                val canSave = trimmedInput.isNotEmpty() && trimmedInput != initialKey.trim()
                Button(
                    onClick = { onSaveKey(trimmedInput) },
                    enabled = canSave,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (hasKey) "인증키 변경" else "인증키 저장")
                }
                if (hasKey) {
                    OutlinedButton(
                        onClick = {
                            inputKey = ""
                            onSaveKey("")
                        }
                    ) {
                        Text("삭제", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "인증키는 기기 내부에만 안전하게 보관되며 백업 파일이나 클라우드 백업에는 포함되지 않습니다.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

