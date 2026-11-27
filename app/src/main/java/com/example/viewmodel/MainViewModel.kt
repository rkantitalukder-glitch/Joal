package com.example.viewmodel

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import android.webkit.WebView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.automation.TempMailClient
import com.example.automation.WebViewAutomationEngine
import com.example.data.LicenseRepository
import com.example.data.LocalAccountStore
import com.example.data.TelegramConfigRepository
import com.example.model.AutomationLogEntry
import com.example.model.AutomationStep
import com.example.model.Country2Fa
import com.example.model.LicensePlan
import com.example.model.LicenseRecord
import com.example.model.SavedAccountRecord
import com.example.model.TelegramChannelConfig
import com.example.model.UiState
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainViewModel(
    private val currentUserId: String,
    val deviceId: String,
    private val licenseRepository: LicenseRepository,
    private val telegramConfigRepository: TelegramConfigRepository,
    private val localAccountStore: LocalAccountStore,
    private val automationEngine: WebViewAutomationEngine
) : ViewModel() {

    private val _isAdmin = MutableStateFlow(licenseRepository.isCurrentUserBootstrappedAdmin())
    val isAdmin: StateFlow<Boolean> = _isAdmin.asStateFlow()

    private val _isActivatingKey = MutableStateFlow(false)
    val isActivatingKey: StateFlow<Boolean> = _isActivatingKey.asStateFlow()

    private val _activationMessage = MutableStateFlow<String?>(null)
    val activationMessage: StateFlow<String?> = _activationMessage.asStateFlow()

    private val _adminActionMessage = MutableStateFlow<String?>(null)
    val adminActionMessage: StateFlow<String?> = _adminActionMessage.asStateFlow()

    private val _isGeneratingKey = MutableStateFlow(false)
    val isGeneratingKey: StateFlow<Boolean> = _isGeneratingKey.asStateFlow()

    private val _isSavingTelegramConfig = MutableStateFlow(false)
    val isSavingTelegramConfig: StateFlow<Boolean> = _isSavingTelegramConfig.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _currentStep = MutableStateFlow(AutomationStep.IDLE)
    val currentStep: StateFlow<AutomationStep> = _currentStep.asStateFlow()

    private val _completedCount = MutableStateFlow(0)
    val completedCount: StateFlow<Int> = _completedCount.asStateFlow()

    private val _currentWebUrl = MutableStateFlow("about:blank")
    val currentWebUrl: StateFlow<String> = _currentWebUrl.asStateFlow()

    private val _logs = MutableStateFlow<List<AutomationLogEntry>>(emptyList())
    val logs: StateFlow<List<AutomationLogEntry>> = _logs.asStateFlow()

    private var logSequence = 0L
    private var automationJob: Job? = null

    val savedPassword: StateFlow<String> = localAccountStore.accountPassword
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val selectedCountry: StateFlow<Country2Fa> = localAccountStore.selectedCountry
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Country2Fa.BD)

    val storedLicenseKey: StateFlow<String> = localAccountStore.activeLicenseKey
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val joinedTelegramUrl: StateFlow<String> = localAccountStore.joinedTelegramUrl
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val telegramConfig: StateFlow<TelegramChannelConfig> =
        telegramConfigRepository.observeTelegramConfig(currentUserId)
            .catch { emit(TelegramChannelConfig()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TelegramChannelConfig())

    val hasJoinedTelegramChannel: StateFlow<Boolean> = combine(
        telegramConfig,
        joinedTelegramUrl
    ) { config, joinedUrl ->
        val currentUrl = config.normalizedJoinUrl()
        currentUrl.isNotBlank() && joinedUrl.equals(currentUrl, ignoreCase = true)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val savedAccounts: StateFlow<List<SavedAccountRecord>> = localAccountStore.savedAccounts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val myLicensesState: StateFlow<UiState<List<LicenseRecord>>> =
        licenseRepository.observeMyLicenses(currentUserId)
            .map<List<LicenseRecord>, UiState<List<LicenseRecord>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                emit(UiState.Error(firestoreError?.localizedMessage ?: error.localizedMessage ?: "Failed to load license"))
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UiState.Loading)

    val activeLicense: StateFlow<LicenseRecord?> = combine(
        myLicensesState,
        storedLicenseKey
    ) { state, preferredKey ->
        val list = (state as? UiState.Success)?.data ?: return@combine null
        val usable = list.filter { it.isUsableOnDevice(deviceId) }
        usable.firstOrNull { it.keyCode.equals(preferredKey, ignoreCase = true) }
            ?: usable.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val adminLicensesState: StateFlow<UiState<List<LicenseRecord>>> = _isAdmin
        .flatMapLatest { admin ->
            if (!admin) {
                flowOf(UiState.Success(emptyList()))
            } else {
                licenseRepository.observeAllLicensesAdmin()
                    .map<List<LicenseRecord>, UiState<List<LicenseRecord>>> { UiState.Success(it) }
                    .catch { error ->
                        val firestoreError = generateSequence(error) { it.cause }
                            .filterIsInstance<FirebaseFirestoreException>()
                            .firstOrNull()
                        if (firestoreError == null && error is CancellationException) throw error
                        emit(
                            UiState.Error(
                                firestoreError?.localizedMessage ?: error.localizedMessage ?: "Failed to load keys"
                            )
                        )
                    }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UiState.Loading)

    init {
        viewModelScope.launch {
            _isAdmin.value = licenseRepository.checkIsAdmin(currentUserId)
        }
    }

    fun clearActivationMessage() {
        _activationMessage.value = null
    }

    fun clearAdminActionMessage() {
        _adminActionMessage.value = null
    }

    fun activateLicense(rawKey: String) {
        if (_isActivatingKey.value) return
        viewModelScope.launch {
            _isActivatingKey.value = true
            _activationMessage.value = null
            val res = licenseRepository.activateLicenseKey(rawKey, deviceId)
            res.onSuccess { activated ->
                localAccountStore.saveActiveLicenseKey(activated.keyCode)
                _activationMessage.value = "License ${activated.keyCode} activated (${activated.remainingDaysLabel()})."
            }.onFailure { err ->
                _activationMessage.value = err.message ?: "Activation failed"
            }
            _isActivatingKey.value = false
        }
    }

    fun generateAdminLicense(plan: LicensePlan, maxDevices: Int, note: String) {
        if (_isGeneratingKey.value) return
        viewModelScope.launch {
            _isGeneratingKey.value = true
            _adminActionMessage.value = null
            val res = licenseRepository.createLicenseKey(plan, maxDevices, note)
            res.onSuccess { created ->
                _adminActionMessage.value = "Generated ${created.keyCode} (${plan.label}, max $maxDevices device)"
            }.onFailure { err ->
                _adminActionMessage.value = "Create failed: ${err.message}"
            }
            _isGeneratingKey.value = false
        }
    }

    fun toggleRevokeAdmin(record: LicenseRecord) {
        viewModelScope.launch {
            val nextStatus = when (record.status) {
                "revoked" -> if (record.ownerUid.isNotBlank()) "active" else "unused"
                else -> "revoked"
            }
            licenseRepository.updateLicenseStatusAdmin(record.keyCode, nextStatus)
                .onSuccess {
                    _adminActionMessage.value = "${record.keyCode} -> $nextStatus"
                }
                .onFailure { err ->
                    _adminActionMessage.value = "Update failed: ${err.message}"
                }
        }
    }

    fun resetDevicesAdmin(keyCode: String) {
        viewModelScope.launch {
            licenseRepository.resetLicenseDevicesAdmin(keyCode)
                .onSuccess { _adminActionMessage.value = "Cleared bound devices for $keyCode" }
                .onFailure { err -> _adminActionMessage.value = "Reset failed: ${err.message}" }
        }
    }

    fun deleteLicenseAdmin(keyCode: String) {
        viewModelScope.launch {
            licenseRepository.deleteLicenseAdmin(keyCode)
                .onSuccess { _adminActionMessage.value = "Deleted $keyCode" }
                .onFailure { err -> _adminActionMessage.value = "Delete failed: ${err.message}" }
        }
    }

    fun saveTelegramConfigAdmin(
        title: String,
        rawUrl: String,
        description: String,
        requireJoinBeforeRun: Boolean
    ) {
        if (_isSavingTelegramConfig.value) return
        viewModelScope.launch {
            _isSavingTelegramConfig.value = true
            _adminActionMessage.value = null
            telegramConfigRepository.saveTelegramConfig(
                channelTitle = title,
                rawChannelUrl = rawUrl,
                description = description,
                requireJoinBeforeRun = requireJoinBeforeRun
            ).onSuccess { saved ->
                _adminActionMessage.value = if (saved.hasConfiguredChannel()) {
                    "Telegram channel updated: ${saved.normalizedJoinUrl()}"
                } else {
                    "Telegram channel link cleared."
                }
            }.onFailure { err ->
                _adminActionMessage.value = "Telegram save failed: ${err.message}"
            }
            _isSavingTelegramConfig.value = false
        }
    }

    fun markTelegramChannelJoined(normalizedUrl: String) {
        if (normalizedUrl.isBlank()) return
        viewModelScope.launch {
            localAccountStore.markTelegramJoined(normalizedUrl)
            appendLog("Opened Telegram channel: $normalizedUrl", isError = false)
        }
    }

    fun attachWebView(webView: WebView) {
        automationEngine.attachWebView(webView) { url ->
            _currentWebUrl.value = url
        }
    }

    fun detachWebView(webView: WebView) {
        automationEngine.detachWebView(webView)
    }

    fun updatePassword(password: String) {
        viewModelScope.launch {
            localAccountStore.savePassword(password)
        }
    }

    fun updateCountry(country: Country2Fa) {
        viewModelScope.launch {
            localAccountStore.saveCountry(country)
        }
    }

    fun startAutomation(passwordInput: String, country: Country2Fa) {
        if (_isRunning.value) return
        val tg = telegramConfig.value
        if (tg.requireJoinBeforeRun && tg.hasConfiguredChannel() && !hasJoinedTelegramChannel.value) {
            appendLog("Please join the Telegram channel before starting automation.", isError = true)
            return
        }
        val cleanPwd = passwordInput.trim()
        if (cleanPwd.length < 6) {
            appendLog("Password must be at least 6 characters before starting.", isError = true)
            return
        }
        val active = activeLicense.value
        if (active == null || !active.isUsableOnDevice(deviceId)) {
            appendLog("Valid active license required to run automation.", isError = true)
            return
        }

        _isRunning.value = true
        _currentStep.value = AutomationStep.STARTING
        appendLog("Runner started (${country.displayName} ${country.dialCode}).", isError = false)

        automationJob = viewModelScope.launch {
            localAccountStore.savePassword(cleanPwd)
            localAccountStore.saveCountry(country)
            try {
                automationEngine.runAutomationLoop(
                    password = cleanPwd,
                    country = country,
                    onStepChanged = { step -> _currentStep.value = step },
                    onLog = { msg, err -> appendLog(msg, err) },
                    onAccountCompleted = { record ->
                        localAccountStore.upsertSavedAccount(record)
                        _completedCount.value += 1
                    }
                )
            } finally {
                _isRunning.value = false
                _currentStep.value = AutomationStep.IDLE
            }
        }
    }

    fun stopAutomation() {
        automationEngine.requestStop()
        automationJob?.cancel()
        automationJob = null
        _isRunning.value = false
        _currentStep.value = AutomationStep.IDLE
        appendLog("Runner stopped by user.", isError = false)
    }

    fun wipeSessionNow() {
        if (_isRunning.value) return
        viewModelScope.launch {
            automationEngine.wipeSessionAndCookies { msg ->
                appendLog(msg, isError = false)
            }
        }
    }

    fun clearSavedAccounts() {
        viewModelScope.launch {
            localAccountStore.clearSavedAccounts()
            appendLog("Cleared saved accounts from vault.", isError = false)
        }
    }

    private val logTimeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    private fun appendLog(message: String, isError: Boolean) {
        val ts = logTimeFormat.format(Date())
        val entry = AutomationLogEntry(
            id = ++logSequence,
            timestamp = ts,
            message = message,
            isError = isError
        )
        val current = _logs.value
        _logs.value = if (current.size >= 120) {
            current.drop(current.size - 119) + entry
        } else {
            current + entry
        }
    }

    override fun onCleared() {
        automationEngine.requestStop()
        automationJob?.cancel()
        super.onCleared()
    }

    companion object {
        @SuppressLint("HardwareIds")
        fun resolveDeviceId(context: Context): String {
            val raw = Settings.Secure.getString(
                context.applicationContext.contentResolver,
                Settings.Secure.ANDROID_ID
            ) ?: "android-unknown"
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(raw.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }.take(20)
            return "DEV-$hex"
        }

        fun provideFactory(
            context: Context,
            currentUserId: String
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContext = context.applicationContext
                MainViewModel(
                    currentUserId = currentUserId,
                    deviceId = resolveDeviceId(appContext),
                    licenseRepository = LicenseRepository(appContext),
                    telegramConfigRepository = TelegramConfigRepository(appContext),
                    localAccountStore = LocalAccountStore(appContext),
                    automationEngine = WebViewAutomationEngine(TempMailClient())
                )
            }
        }
    }
}
