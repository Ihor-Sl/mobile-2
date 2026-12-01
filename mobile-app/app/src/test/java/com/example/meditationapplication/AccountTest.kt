package com.example.meditationapplication

import com.example.meditationapplication.data.db.FavoriteEntity
import com.example.meditationapplication.data.db.SessionEntity
import com.example.meditationapplication.data.model.SessionType
import com.example.meditationapplication.data.remote.SyncPayload
import com.example.meditationapplication.data.remote.toDto
import com.example.meditationapplication.data.remote.toEntity
import com.example.meditationapplication.data.repository.Account
import com.example.meditationapplication.data.repository.AccountRepository
import com.example.meditationapplication.data.repository.AuthResult
import com.example.meditationapplication.data.repository.DeleteAccountResult
import com.example.meditationapplication.data.repository.LogoutResult
import com.example.meditationapplication.data.repository.SyncResult
import com.example.meditationapplication.ui.account.AuthViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SyncPayloadTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `сесія без змін проходить шлях до сервера і назад`() {
        val local = SessionEntity(
            id = 7, type = SessionType.GUIDED, meditationId = "stress_relief",
            startedAt = 1792080900000, durationSec = 600, uuid = "7f3c2b10-4d5e-4a6b-9c8d-1e2f3a4ba91e",
        )
        val text = json.encodeToString(SyncPayload.serializer(), SyncPayload(sessions = listOf(local.toDto())))
        val restored = json.decodeFromString(SyncPayload.serializer(), text).sessions.single().toEntity()
        // id лишається локальним, а отриманий із сервера запис уже синхронізований
        assertEquals(local.copy(id = 0, synced = true), restored)
    }

    @Test
    fun `відповідь сервера з null і новими полями читається`() {
        val text = """
            {"sessions":[{"uuid":"u","type":"TIMER","meditationId":null,"startedAt":1,"durationSec":5,"extra":1}],
             "favorites":[{"meditationId":"deep_sleep","addedAt":1,"updatedAt":2,"deletedAt":null}]}
        """
        val payload = json.decodeFromString(SyncPayload.serializer(), text)
        assertNull(payload.sessions.single().meditationId)
        assertEquals(
            FavoriteEntity("deep_sleep", addedAt = 1, updatedAt = 2, synced = true),
            payload.favorites.single().toEntity(),
        )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {
    private val repository = FakeAccountRepository()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `успішний вхід закриває екран`() {
        val viewModel = AuthViewModel(repository)
        viewModel.submit("me@example.com", "password123")
        assertTrue(viewModel.uiState.value.isDone)
        assertNull(viewModel.uiState.value.error)
        assertFalse(repository.wasRegister)
    }

    @Test
    fun `кожна помилка сервера має власне повідомлення`() {
        val expected = mapOf(
            AuthResult.EMAIL_TAKEN to R.string.auth_error_email_taken,
            AuthResult.WRONG_CREDENTIALS to R.string.auth_error_wrong,
            AuthResult.INVALID_FORMAT to R.string.auth_error_format,
            AuthResult.TOO_MANY_ATTEMPTS to R.string.auth_error_too_many,
            AuthResult.SERVER_UNAVAILABLE to R.string.server_unavailable,
        )
        expected.forEach { (result, message) ->
            repository.authResult = CompletableDeferred(result)
            val viewModel = AuthViewModel(repository)
            viewModel.submit("me@example.com", "password123")
            assertEquals(message, viewModel.uiState.value.error)
            assertFalse(viewModel.uiState.value.isDone)
        }
    }

    @Test
    fun `повторне натискання під час запиту не надсилає його вдруге`() {
        repository.authResult = CompletableDeferred()
        val viewModel = AuthViewModel(repository)
        viewModel.toggleMode()
        viewModel.submit("me@example.com", "password123")
        viewModel.submit("me@example.com", "password123")
        assertTrue(viewModel.uiState.value.isLoading)
        assertEquals(1, repository.signInCalls)
        assertTrue(repository.wasRegister)
    }

    @Test
    fun `після завершення сесії вхід можливий лише в той самий акаунт`() {
        repository.account.value = Account("owner@example.com", isSessionExpired = true, lastSyncAt = null)
        val viewModel = AuthViewModel(repository)
        viewModel.submit("other@example.com", "password123")
        assertEquals("owner@example.com", viewModel.uiState.value.lockedEmail)
        assertEquals("owner@example.com", repository.lastEmail)
    }
}

private class FakeAccountRepository : AccountRepository {
    override val account = MutableStateFlow<Account?>(null)
    var authResult = CompletableDeferred(AuthResult.SUCCESS)
    var signInCalls = 0
    var lastEmail: String? = null
    var wasRegister = false

    override suspend fun signIn(email: String, password: String, register: Boolean): AuthResult {
        signInCalls++
        lastEmail = email
        wasRegister = register
        return authResult.await()
    }

    override suspend fun sync() = SyncResult.SUCCESS
    override suspend fun logout(force: Boolean) = LogoutResult.DONE
    override suspend fun deleteAccount() = DeleteAccountResult.DONE
}
