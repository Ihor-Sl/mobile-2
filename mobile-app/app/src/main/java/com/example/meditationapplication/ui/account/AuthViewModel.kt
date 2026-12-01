package com.example.meditationapplication.ui.account

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.meditationapplication.R
import com.example.meditationapplication.data.repository.AccountRepository
import com.example.meditationapplication.data.repository.AuthResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AuthUiState(
    /** Email акаунта, сесія якого завершилась: повторний вхід можливий лише в нього. */
    val lockedEmail: String? = null,
    val isRegister: Boolean = false,
    val isLoading: Boolean = false,
    @param:StringRes val error: Int? = null,
    val isDone: Boolean = false,
)

class AuthViewModel(private val accountRepository: AccountRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val email = accountRepository.account.first()?.email
            _uiState.update { it.copy(lockedEmail = email) }
        }
    }

    fun toggleMode() = _uiState.update { it.copy(isRegister = !it.isRegister, error = null) }

    fun onLocalNetworkDenied() = _uiState.update { it.copy(error = R.string.local_network_denied) }

    fun submit(email: String, password: String) {
        val state = _uiState.value
        if (state.isLoading) return
        _uiState.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            val result = accountRepository.signIn(state.lockedEmail ?: email, password, state.isRegister)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isDone = result == AuthResult.SUCCESS,
                    error = when (result) {
                        AuthResult.SUCCESS -> null
                        AuthResult.EMAIL_TAKEN -> R.string.auth_error_email_taken
                        AuthResult.WRONG_CREDENTIALS -> R.string.auth_error_wrong
                        AuthResult.INVALID_FORMAT -> R.string.auth_error_format
                        AuthResult.TOO_MANY_ATTEMPTS -> R.string.auth_error_too_many
                        AuthResult.SERVER_UNAVAILABLE -> R.string.server_unavailable
                    },
                )
            }
        }
    }
}
