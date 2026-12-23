package com.naverland.tracker.ui.viewmodel

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.naverland.tracker.NaverLandTrackerApp
import com.naverland.tracker.data.backup.AutoBackupState
import com.naverland.tracker.data.backup.BackupFormat
import com.naverland.tracker.data.backup.BackupSummary
import com.naverland.tracker.data.local.SyncSettingsState
import com.naverland.tracker.data.local.entity.ComplexEntity
import com.naverland.tracker.data.local.entity.SyncLogEntity
import com.naverland.tracker.data.remote.dto.SearchComplexItem
import com.naverland.tracker.data.repository.ComplexRepository
import com.naverland.tracker.util.AlertSettings
import com.naverland.tracker.util.NaverLandUrlParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDateTime

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as NaverLandTrackerApp
    private val repository = app.repository
    private val syncPreferences = app.syncPreferences
    private val scheduleManager = app.syncScheduleManager

    val complexes: StateFlow<List<ComplexEntity>> = repository.observeAllComplexes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val syncLogs: StateFlow<List<SyncLogEntity>> = repository.observeSyncLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val syncSettings: StateFlow<SyncSettingsState> = syncPreferences.settingsFlow

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _searchResults = MutableStateFlow<List<SearchComplexItem>>(emptyList())
    val searchResults: StateFlow<List<SearchComplexItem>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    /** 단지 추가 대화상자 안에 표시할 오류 (검색 실패·추가 실패) */
    private val _addDialogError = MutableStateFlow<String?>(null)
    val addDialogError: StateFlow<String?> = _addDialogError.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private var searchJob: Job? = null

    fun dismissBannerMessage() {
        _bannerMessage.value = null
    }

    fun syncAllComplexesNow() {
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            try {
                val result = repository.syncAllComplexes(triggerType = ComplexRepository.TRIGGER_MANUAL)
                _bannerMessage.value = result.log.message
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _bannerMessage.value = "동기화 실패: ${e.message}"
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun syncSingleComplexNow(complexNo: String) {
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            try {
                val updated = repository.syncSingleComplex(complexNo)
                _bannerMessage.value = "'${updated.complexName}' 동기화 완료"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _bannerMessage.value = "동기화 실패: ${e.message}"
            } finally {
                _isSyncing.value = false
            }
        }
    }

    /** 단지 추가 대화상자를 열 때 이전 검색 상태를 지웁니다. */
    fun resetAddDialog() {
        searchJob?.cancel()
        _searchResults.value = emptyList()
        _isSearching.value = false
        _addDialogError.value = null
    }

    fun onSearchInputChanged(rawInput: String) {
        searchJob?.cancel()
        _addDialogError.value = null
        _isSearching.value = false

        val parsed = NaverLandUrlParser.parseInput(rawInput)
        if (parsed.complexNo != null) {
            // URL·단지번호 입력: 검색 없이 바로 등록 후보로 표시
            _searchResults.value = listOf(
                SearchComplexItem(
                    complexNo = parsed.complexNo,
                    complexName = "단지번호 ${parsed.complexNo}",
                    cortarAddress = "등록하면 네이버 부동산에서 단지 정보를 가져옵니다"
                )
            )
            return
        }

        val keyword = parsed.searchKeyword.orEmpty()
        if (keyword.length < MIN_SEARCH_KEYWORD_LENGTH) {
            _searchResults.value = emptyList()
            return
        }

        // 입력이 멈춘 뒤에만 검색합니다(글자마다 요청하지 않음). 새 입력이 오면 이전 검색은 취소됩니다.
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            _isSearching.value = true
            try {
                _searchResults.value = repository.searchComplexes(keyword)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _searchResults.value = emptyList()
                _addDialogError.value = "검색 실패: ${e.message}"
            } finally {
                _isSearching.value = false
            }
        }
    }

    fun addComplex(complexNo: String, onAdded: (String) -> Unit = {}) {
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            _addDialogError.value = null
            try {
                repository.addAndSyncComplex(complexNo)
                    .onSuccess { entity ->
                        _bannerMessage.value = "'${entity.complexName}' 단지를 추가했습니다."
                        onAdded(entity.complexNo)
                    }
                    .onFailure { err ->
                        _addDialogError.value = "추가 실패: ${err.message}"
                    }
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun deleteComplex(complexNo: String) {
        viewModelScope.launch {
            repository.deleteComplex(complexNo)
            _bannerMessage.value = "관심 단지를 삭제했습니다."
        }
    }

    // --- 자동 동기화 스케줄 설정 ---
    fun setAutoSyncEnabled(enabled: Boolean) {
        syncPreferences.updateAutoSyncEnabled(enabled)
        scheduleManager.applyCurrentSchedule(settingsChanged = true)
    }

    fun setSyncTime(hour: Int, minute: Int) {
        syncPreferences.updateSyncTime(hour, minute)
        scheduleManager.applyCurrentSchedule(settingsChanged = true)
        _bannerMessage.value = String.format("매일 %02d:%02d에 자동 동기화합니다.", hour, minute)
    }

    fun setWifiOnly(wifiOnly: Boolean) {
        syncPreferences.updateWifiOnly(wifiOnly)
        scheduleManager.applyCurrentSchedule(settingsChanged = true)
    }

    fun setNotifyOnComplete(notify: Boolean) {
        syncPreferences.updateNotifyOnComplete(notify)
    }

    // --- 변동 알림 조건 ---
    val alertSettings: StateFlow<AlertSettings> = syncPreferences.alertSettingsFlow

    fun updateAlertSettings(settings: AlertSettings) {
        syncPreferences.updateAlertSettings(settings)
    }

    // --- 공공데이터포털 국토부 실거래 상세 API 인증키 ---
    fun getMolitApiKey(): String = syncPreferences.molitApiKey

    fun saveMolitApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        viewModelScope.launch {
            repository.updateMolitApiKey(trimmed)
            _bannerMessage.value = if (trimmed.isEmpty()) {
                "국토부 실거래 API 인증키를 삭제했습니다."
            } else {
                "국토부 실거래 API 인증키를 저장했습니다. 다음 동기화부터 등기·동 정보를 병합합니다."
            }
        }
    }

    /** 정확 알람 권한 등 시스템 설정이 바뀌었을 수 있을 때 스케줄을 다시 적용합니다. */
    fun reapplySchedule() {
        scheduleManager.applyCurrentSchedule()
    }

    fun canScheduleExactAlarms(): Boolean = scheduleManager.canScheduleExactAlarms()

    // --- 기록 백업 · 복원 ---
    enum class BackupTask { EXPORTING, READING, RESTORING }

    data class BackupUiState(
        val running: BackupTask? = null,
        val message: String? = null,
        val isError: Boolean = false,
        /** 사용자가 고른 백업의 내용. 값이 있으면 복원할지 묻는 창을 띄웁니다. */
        val pendingRestore: BackupSummary? = null
    )

    private val _backupState = MutableStateFlow(BackupUiState())
    val backupState: StateFlow<BackupUiState> = _backupState.asStateFlow()

    val autoBackupState: StateFlow<AutoBackupState> = repository.autoBackupState

    fun suggestedBackupFileName(): String = BackupFormat.fileName(LocalDateTime.now())

    /** 사용자가 저장 창에서 고른 위치([uri])에 백업 파일을 씁니다. */
    fun exportBackup(uri: Uri) {
        if (_backupState.value.running != null) return
        viewModelScope.launch {
            _backupState.value = BackupUiState(running = BackupTask.EXPORTING)
            try {
                val summary = withContext(Dispatchers.IO) {
                    val stream = app.contentResolver.openOutputStream(uri)
                        ?: throw IOException("파일을 열 수 없습니다")
                    stream.use { repository.writeBackup(it) }
                }
                _backupState.value = BackupUiState(message = "백업 파일을 만들었습니다 · ${summary.describe()}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 저장 창이 미리 만들어 둔 빈 파일이 백업처럼 남지 않게 지웁니다.
                withContext(Dispatchers.IO) {
                    try {
                        DocumentsContract.deleteDocument(app.contentResolver, uri)
                    } catch (_: Exception) {
                    }
                }
                _backupState.value = BackupUiState(message = "백업 실패: ${e.message}", isError = true)
            }
        }
    }

    /** 사용자가 고른 파일([uri])을 읽어 복원할 수 있는 백업인지 확인합니다. 기록은 아직 바뀌지 않습니다. */
    fun readBackupForRestore(uri: Uri) {
        if (_backupState.value.running != null) return
        viewModelScope.launch {
            _backupState.value = BackupUiState(running = BackupTask.READING)
            try {
                val summary = withContext(Dispatchers.IO) {
                    val stream = app.contentResolver.openInputStream(uri)
                        ?: throw IOException("파일을 열 수 없습니다")
                    stream.use { repository.stageBackup(it) }
                }
                _backupState.value = BackupUiState(pendingRestore = summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _backupState.value = BackupUiState(message = "복원할 수 없습니다: ${e.message}", isError = true)
            }
        }
    }

    fun confirmRestore() {
        if (_backupState.value.running != null || _backupState.value.pendingRestore == null) return
        viewModelScope.launch {
            _backupState.value = BackupUiState(running = BackupTask.RESTORING)
            try {
                val summary = repository.restoreStagedBackup()
                _backupState.value = BackupUiState(message = "백업에서 복원했습니다 · ${summary.describe()}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _backupState.value = BackupUiState(message = "복원 실패: ${e.message}", isError = true)
            }
        }
    }

    fun cancelRestore() {
        if (_backupState.value.running != null || _backupState.value.pendingRestore == null) return
        viewModelScope.launch {
            // 풀어 둔 파일을 다 지울 때까지는 다른 백업을 고르지 못하게 합니다(새로 고른 것을 지우지 않도록).
            _backupState.value = BackupUiState(running = BackupTask.READING)
            try {
                repository.discardStagedBackup()
            } finally {
                _backupState.value = BackupUiState()
            }
        }
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 400L
        private const val MIN_SEARCH_KEYWORD_LENGTH = 2
    }
}
