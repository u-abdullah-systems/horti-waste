package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppDatabase
import com.example.data.model.CollectionRecord
import com.example.data.model.ColonyOverview
import com.example.data.model.DailySummary
import com.example.data.repository.CollectionRepository
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import com.example.util.DateFormatters

import com.example.data.sync.CloudSyncStatus
import com.example.data.sync.DeviceApprovalState
import com.example.data.sync.DeviceApprovalStatus
import com.example.data.sync.FirestoreSyncManager

class CollectionViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: CollectionRepository
    private val syncManager: FirestoreSyncManager

    val syncStatus: StateFlow<CloudSyncStatus>
    val deviceApprovalState: StateFlow<DeviceApprovalState>

    val todayDateString: String = DateFormatters.formatDateKey()

    val houseTypes = listOf("G", "H", "F", "E", "D", "C", "B")

    // Preferences
    private val prefs = application.getSharedPreferences("horti_collector_prefs", Context.MODE_PRIVATE)

    // Theme Mode: Default to clean white light theme, persisted in preferences
    private val _themeMode = MutableStateFlow(
        when (prefs.getString("theme_mode", "LIGHT")) {
            "DARK" -> ThemeMode.DARK
            else -> ThemeMode.LIGHT
        }
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    // Active bottom navigation destination: 0 = Log Waste, 1 = History & Totals
    private val _selectedTab = MutableStateFlow(0)
    val selectedTab: StateFlow<Int> = _selectedTab.asStateFlow()

    // Form State
    private val _defaultHouseType = MutableStateFlow(
        prefs.getString("default_house_type", "G")?.takeIf { it in houseTypes } ?: "G"
    )
    val defaultHouseType: StateFlow<String> = _defaultHouseType.asStateFlow()

    private val _selectedHouseType = MutableStateFlow(_defaultHouseType.value)
    val selectedHouseType: StateFlow<String> = _selectedHouseType.asStateFlow()

    private val _houseNumber = MutableStateFlow("1")
    val houseNumber: StateFlow<String> = _houseNumber.asStateFlow()

    private val _isSegregated = MutableStateFlow(true)
    val isSegregated: StateFlow<Boolean> = _isSegregated.asStateFlow()

    private val _collectorNotes = MutableStateFlow("")
    val collectorNotes: StateFlow<String> = _collectorNotes.asStateFlow()

    private val _autoIncrement = MutableStateFlow(prefs.getBoolean("auto_increment", true))
    val autoIncrement: StateFlow<Boolean> = _autoIncrement.asStateFlow()

    private val _hapticsEnabled = MutableStateFlow(prefs.getBoolean("haptics_enabled", true))
    val hapticsEnabled: StateFlow<Boolean> = _hapticsEnabled.asStateFlow()

    // Feedback message
    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    // Report selected date (defaults to today)
    private val _selectedReportDate = MutableStateFlow(todayDateString)
    val selectedReportDate: StateFlow<String> = _selectedReportDate.asStateFlow()

    // House search query in History tab
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    // Collector/User Name
    private val _userName = MutableStateFlow(prefs.getString("collector_user_name", "") ?: "")
    val userName: StateFlow<String> = _userName.asStateFlow()

    private val _showUserNameDialog = MutableStateFlow(false)
    val showUserNameDialog: StateFlow<Boolean> = _showUserNameDialog.asStateFlow()

    private val _showSettingsSheet = MutableStateFlow(false)
    val showSettingsSheet: StateFlow<Boolean> = _showSettingsSheet.asStateFlow()

    init {
        val db = AppDatabase.getDatabase(application)
        repository = CollectionRepository(db.collectionDao(), db.incineratorDao())
        syncManager = FirestoreSyncManager.getInstance(application)
        syncStatus = syncManager.syncStatus
        deviceApprovalState = syncManager.deviceApprovalState

        viewModelScope.launch {
            syncManager.deviceApprovalState.collect { approval ->
                if (approval.workerName.isNotBlank() && _userName.value.isBlank()) {
                    _userName.value = approval.workerName
                    prefs.edit().putString("collector_user_name", approval.workerName).apply()
                }
                if (approval.status == DeviceApprovalStatus.APPROVED && _userName.value.isBlank() && approval.workerName.isBlank()) {
                    _showUserNameDialog.value = true
                }
            }
        }

        viewModelScope.launch {
            if (!prefs.getBoolean("sample_data_cleared_v1", false)) {
                repository.clearAllRecords()
                prefs.edit().putBoolean("sample_data_cleared_v1", true).apply()
            }
        }

        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            var hasSyncedNonZero = false
            repository.getDailySummaryFlow(todayDateString)
                .distinctUntilChanged()
                .debounce(500L)
                .collect { summary ->
                    if (summary.totalHouses == 0 && !hasSyncedNonZero) return@collect
                    if (summary.totalHouses > 0) hasSyncedNonZero = true
                    val collector = _userName.value.ifBlank { "Staff Member" }
                    syncManager.syncDailySummary(summary, loggedBy = collector)
                }
        }
    }

    fun submitDeviceAccessRequest(name: String) {
        val trimmed = name.trim()
        if (trimmed.length < 2) return
        _userName.value = trimmed
        prefs.edit().putString("collector_user_name", trimmed).apply()
        syncManager.submitDeviceApprovalRequest(trimmed)
    }

    fun updatePendingDeviceName(name: String) {
        val trimmed = name.trim()
        if (trimmed.length < 2) return
        _userName.value = trimmed
        prefs.edit().putString("collector_user_name", trimmed).apply()
        syncManager.updateDeviceWorkerName(trimmed)
    }

    fun refreshDeviceApproval() {
        syncManager.refreshDeviceApprovalStatus()
    }

    fun saveUserName(name: String) {
        val trimmed = name.trim()
        _userName.value = trimmed
        prefs.edit().putString("collector_user_name", trimmed).apply()
        _showUserNameDialog.value = false
        syncManager.updateDeviceWorkerName(trimmed)
    }

    fun openUserNameDialog() {
        _showUserNameDialog.value = true
    }

    fun closeUserNameDialog() {
        if (_userName.value.isNotBlank()) {
            _showUserNameDialog.value = false
        }
    }

    fun openSettingsSheet() {
        _showSettingsSheet.value = true
    }

    fun closeSettingsSheet() {
        _showSettingsSheet.value = false
    }

    fun logoutDevice() {
        _showSettingsSheet.value = false
        _showUserNameDialog.value = false
        _selectedTab.value = 0
        _userName.value = ""
        prefs.edit().remove("collector_user_name").apply()
        syncManager.logoutDevice()
    }

    // Live list of records collected today
    val todayRecords: StateFlow<List<CollectionRecord>> = repository.getRecordsForDate(todayDateString)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Today's summary
    val todaySummary: StateFlow<DailySummary> = repository.getDailySummaryFlow(todayDateString)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = DailySummary(todayDateString, 0, 0, 0)
        )

    // Today's detailed colony overview (with type breakdown)
    val todayOverview: StateFlow<ColonyOverview> = repository.getColonyOverviewFlow(todayDateString)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ColonyOverview(todayDateString, 0, 0, 0, emptyList(), emptyList())
        )

    // Overview for the selected date in History
    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedDateOverview: StateFlow<ColonyOverview> = _selectedReportDate.flatMapLatest { date ->
        repository.getColonyOverviewFlow(date)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ColonyOverview(todayDateString, 0, 0, 0, emptyList(), emptyList())
    )

    // All distinct recorded dates
    val allRecordedDates: StateFlow<List<String>> = repository.allDates
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = listOf(todayDateString)
        )

    // Daily summaries for the interactive stacked bar graph
    val allDailySummaries: StateFlow<List<DailySummary>> = repository.getAllDailySummaries()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Check if the currently selected house was already recorded today
    val currentHouseExistingRecord: StateFlow<CollectionRecord?> = combine(
        _selectedHouseType,
        _houseNumber,
        todayRecords
    ) { type, number, records ->
        records.firstOrNull {
            it.houseType.equals(type, ignoreCase = true) &&
            it.houseNumber.trim().equals(number.trim(), ignoreCase = true)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    // Search results in history tab (debounced to avoid querying SQLite on every keystroke)
    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val searchResults: StateFlow<List<CollectionRecord>> = _searchQuery
        .debounce(150L)
        .distinctUntilChanged()
        .flatMapLatest { query ->
            if (query.isBlank()) {
                repository.getRecordsForDate(todayDateString)
            } else {
                repository.searchRecords(query)
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    fun selectTab(tabIndex: Int) {
        _selectedTab.value = tabIndex
    }

    fun setThemeMode(mode: ThemeMode) {
        val normalized = if (mode == ThemeMode.DARK) ThemeMode.DARK else ThemeMode.LIGHT
        _themeMode.value = normalized
        prefs.edit().putString("theme_mode", normalized.name).apply()
    }

    fun setDefaultHouseType(type: String) {
        if (type in houseTypes) {
            _defaultHouseType.value = type
            _selectedHouseType.value = type
            prefs.edit().putString("default_house_type", type).apply()
            _feedbackMessage.value = "Default block set to Type $type"
        }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        _hapticsEnabled.value = enabled
        prefs.edit().putBoolean("haptics_enabled", enabled).apply()
        if (enabled) triggerHaptic(35)
    }

    fun selectHouseType(type: String) {
        _selectedHouseType.value = type
    }

    fun setHouseNumber(number: String) {
        _houseNumber.value = number
    }

    fun appendDigitToHouseNumber(digit: String) {
        val current = _houseNumber.value
        if (current == "0" || current.isEmpty()) {
            _houseNumber.value = digit
        } else if (current.length < 5) {
            _houseNumber.value = current + digit
        }
    }

    fun backspaceHouseNumber() {
        val current = _houseNumber.value
        if (current.isNotEmpty()) {
            _houseNumber.value = current.dropLast(1)
        }
    }

    fun incrementHouseNumber() {
        val current = _houseNumber.value.toIntOrNull()
        if (current != null) {
            _houseNumber.value = (current + 1).toString()
        }
    }

    fun decrementHouseNumber() {
        val current = _houseNumber.value.toIntOrNull()
        if (current != null && current > 1) {
            _houseNumber.value = (current - 1).toString()
        }
    }

    fun setSegregated(segregated: Boolean) {
        _isSegregated.value = segregated
        triggerHaptic(50)
    }

    fun toggleSegregated() {
        _isSegregated.value = !_isSegregated.value
        triggerHaptic(50)
    }

    fun setNotes(notes: String) {
        _collectorNotes.value = notes
    }

    fun setAutoIncrement(enabled: Boolean) {
        _autoIncrement.value = enabled
        prefs.edit().putBoolean("auto_increment", enabled).apply()
    }

    fun selectReportDate(date: String) {
        _selectedReportDate.value = date
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun clearFeedback() {
        _feedbackMessage.value = null
    }

    fun submitCollectionRecord() {
        val type = _selectedHouseType.value
        val number = _houseNumber.value.trim()

        if (number.isBlank()) {
            _feedbackMessage.value = "Please enter a house number"
            return
        }

        viewModelScope.launch {
            val record = repository.saveRecord(
                houseType = type,
                houseNumber = number,
                isSegregated = _isSegregated.value,
                dateString = todayDateString,
                notes = _collectorNotes.value
            )

            // Sync to Firebase Firestore (queued in local disk cache when offline, auto-uploaded when online)
            val collector = _userName.value.ifBlank { "Staff Member" }
            syncManager.syncRecord(record, loggedBy = collector)

            triggerHaptic(100)
            val statusText = if (record.isSegregated) "Segregated 🌱" else "Mixed ❌"
            val syncNotice = if (syncStatus.value.isOnline) "Synced to Cloud ☁️" else "Saved to Phone (Offline Queue) 📱"
            _feedbackMessage.value = "Logged ${record.fullAddress} as $statusText • $syncNotice"

            // If auto-increment is enabled, automatically prepare the next house number
            if (_autoIncrement.value) {
                val numInt = number.toIntOrNull()
                if (numInt != null) {
                    _houseNumber.value = (numInt + 1).toString()
                }
            }

            // Reset notes
            _collectorNotes.value = ""
        }
    }

    fun toggleRecordSegregation(record: CollectionRecord) {
        viewModelScope.launch {
            repository.toggleSegregation(record)
            val updated = record.copy(isSegregated = !record.isSegregated)
            val collector = _userName.value.ifBlank { "Staff Member" }
            syncManager.syncRecord(updated, loggedBy = collector)
            triggerHaptic(50)
            val newStatus = if (updated.isSegregated) "Segregated" else "Mixed"
            _feedbackMessage.value = "Updated ${record.fullAddress} to $newStatus"
        }
    }

    fun deleteRecord(record: CollectionRecord) {
        viewModelScope.launch {
            repository.deleteRecord(record)
            syncManager.deleteRecord(record)
            _feedbackMessage.value = "Removed ${record.fullAddress}"
        }
    }

    fun clearAllRecords() {
        viewModelScope.launch {
            repository.clearAllRecords()
            _feedbackMessage.value = "All logs and sample records cleared"
        }
    }

    private fun triggerHaptic(durationMs: Long) {
        if (!_hapticsEnabled.value) return
        try {
            val context = getApplication<Application>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vibratorManager?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(
                        VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(durationMs)
                }
            }
        } catch (_: Exception) {
            // Ignore if vibration is unavailable
        }
    }
}
