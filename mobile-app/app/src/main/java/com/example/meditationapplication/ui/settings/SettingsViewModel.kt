package com.example.meditationapplication.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.meditationapplication.data.model.AppTheme
import com.example.meditationapplication.data.model.UserSettings
import com.example.meditationapplication.data.repository.Account
import com.example.meditationapplication.data.repository.AccountRepository
import com.example.meditationapplication.data.repository.DeleteAccountResult
import com.example.meditationapplication.data.repository.LogoutResult
import com.example.meditationapplication.data.repository.SettingsRepository
import com.example.meditationapplication.data.repository.SyncResult
import com.example.meditationapplication.service.ReminderScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalTime

data class SettingsUiState(
    val settings: UserSettings = UserSettings(),
    val appVersion: String = "",
    val account: Account? = null,
    val isBusy: Boolean = false,
    val syncFailed: Boolean = false,
    val confirmLogout: Boolean = false,
    val confirmDelete: Boolean = false,
    val deleteFailed: Boolean = false,
)

private data class AccountActions(
    val isBusy: Boolean = false,
    val syncFailed: Boolean = false,
    val confirmLogout: Boolean = false,
    val confirmDelete: Boolean = false,
    val deleteFailed: Boolean = false,
)

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val accountRepository: AccountRepository,
    private val reminderScheduler: ReminderScheduler,
    appVersion: String,
) : ViewModel() {

    private val actions = MutableStateFlow(AccountActions())

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settings,
        accountRepository.account,
        actions,
    ) { settings, account, action ->
        SettingsUiState(
            settings = settings,
            appVersion = appVersion,
            account = account,
            isBusy = action.isBusy,
            syncFailed = action.syncFailed,
            confirmLogout = action.confirmLogout,
            confirmDelete = action.confirmDelete,
            deleteFailed = action.deleteFailed,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState(appVersion = appVersion))

    fun setReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val time = settingsRepository.settings.first().reminderTime
            updateReminder(enabled, time)
        }
    }

    fun setReminderTime(time: LocalTime) {
        viewModelScope.launch {
            val enabled = settingsRepository.settings.first().reminderEnabled
            updateReminder(enabled, time)
        }
    }

    fun setTheme(theme: AppTheme) {
        viewModelScope.launch { settingsRepository.setTheme(theme) }
    }

    fun syncNow() {
        if (actions.value.isBusy) return
        actions.update { AccountActions(isBusy = true) }
        viewModelScope.launch {
            val result = accountRepository.sync()
            actions.update {
                it.copy(isBusy = false, syncFailed = result == SyncResult.RETRY || result == SyncResult.FAILED)
            }
        }
    }

    /** Спершу відправляє дані; якщо це не вдалося, просить підтвердити видалення. */
    fun logout(force: Boolean = false) {
        if (actions.value.isBusy) return
        actions.update { it.copy(isBusy = true, confirmLogout = false) }
        viewModelScope.launch {
            val result = accountRepository.logout(force)
            actions.update {
                AccountActions(confirmLogout = result == LogoutResult.HAS_UNSYNCED)
            }
        }
    }

    fun dismissLogout() = actions.update { it.copy(confirmLogout = false) }

    fun askDelete() = actions.update { it.copy(confirmDelete = true, deleteFailed = false) }

    fun dismissDelete() = actions.update { it.copy(confirmDelete = false) }

    fun deleteAccount() {
        if (actions.value.isBusy) return
        actions.update { AccountActions(isBusy = true) }
        viewModelScope.launch {
            val result = accountRepository.deleteAccount()
            actions.update { AccountActions(deleteFailed = result == DeleteAccountResult.FAILED) }
        }
    }

    /** Зберігаємо значення, після чого переплановуємо або скасовуємо щоденне завдання. */
    private suspend fun updateReminder(enabled: Boolean, time: LocalTime) {
        settingsRepository.setReminder(enabled, time)
        if (enabled) reminderScheduler.schedule(time) else reminderScheduler.cancel()
    }
}
