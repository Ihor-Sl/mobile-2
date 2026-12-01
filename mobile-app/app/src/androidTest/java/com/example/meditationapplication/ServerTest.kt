package com.example.meditationapplication

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.meditationapplication.data.db.AppDatabase
import com.example.meditationapplication.data.db.FavoriteEntity
import com.example.meditationapplication.data.db.SessionEntity
import com.example.meditationapplication.data.model.SessionType
import com.example.meditationapplication.data.remote.FavoriteDto
import com.example.meditationapplication.data.remote.Network
import com.example.meditationapplication.data.remote.AuthRequest
import com.example.meditationapplication.data.remote.SyncPayload
import com.example.meditationapplication.data.repository.AuthResult
import com.example.meditationapplication.data.repository.DeleteAccountResult
import com.example.meditationapplication.data.repository.LogoutResult
import com.example.meditationapplication.data.repository.RemoteAccountRepository
import com.example.meditationapplication.data.repository.SyncResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Мережевий шар додатка із запущеним сервером: npm run server:up. */
@RunWith(AndroidJUnit4::class)
class ServerTest {

    @get:Rule
    val localNetwork = LocalNetworkRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val api = Network.meditationApi()
    private val repository = RemoteAccountRepository(context, api, database, {})
    private val email = "android-${UUID.randomUUID()}@example.com"

    @Before
    fun setUp() = runBlocking<Unit> { repository.logout(force = true) }

    @After
    fun tearDown() = runBlocking<Unit> {
        repository.logout(force = true)
        database.close()
    }

    @Test
    fun registrationSendsGuestProgressAndLoginRestoresIt() = runBlocking {
        val session = SessionEntity(
            type = SessionType.GUIDED,
            meditationId = "stress_relief",
            startedAt = 1792080900000,
            durationSec = 600,
            uuid = UUID.randomUUID().toString(),
        )
        database.sessionDao().insert(session)
        database.favoriteDao().upsert(FavoriteEntity("deep_sleep", addedAt = 10))
        assertEquals(AuthResult.SUCCESS, signIn(register = true))
        assertEquals(LogoutResult.DONE, repository.logout())
        assertTrue(database.sessionDao().observeRecent(10).first().isEmpty())

        assertEquals(AuthResult.SUCCESS, signIn())
        val restored = database.sessionDao().observeRecent(10).first().single()
        assertEquals(session.copy(id = restored.id, synced = true), restored)
        assertEquals(listOf("deep_sleep"), database.favoriteDao().observeIds().first())
    }

    @Test
    fun changesFromAnotherDeviceArriveOnSync() = runBlocking {
        database.favoriteDao().upsert(FavoriteEntity("deep_sleep", addedAt = 10))
        signIn(register = true)
        val otherToken = api.login(AuthRequest(email, PASSWORD)).token
        api.sync(
            "Bearer $otherToken",
            SyncPayload(
                favorites = listOf(
                    FavoriteDto("deep_sleep", addedAt = 10, updatedAt = 20, deletedAt = 20),
                    FavoriteDto("focus_5", addedAt = 30, updatedAt = 30),
                ),
            ),
        )
        assertEquals(SyncResult.SUCCESS, repository.sync())
        assertEquals(listOf("focus_5"), database.favoriteDao().observeIds().first())
    }

    @Test
    fun serverErrorsAreShownAsResults() = runBlocking {
        assertEquals(AuthResult.INVALID_FORMAT, repository.signIn(email, "short", register = true))
        assertEquals(AuthResult.SUCCESS, signIn(register = true))
        repository.logout()
        assertEquals(AuthResult.EMAIL_TAKEN, signIn(register = true))
        assertEquals(AuthResult.WRONG_CREDENTIALS, repository.signIn(email, "wrong-password", register = false))
        assertNull(repository.account.first())
    }

    @Test
    fun deletedAccountIsNotAvailableAnymore() = runBlocking {
        signIn(register = true)
        val otherToken = api.login(AuthRequest(email, PASSWORD)).token
        assertEquals(DeleteAccountResult.DONE, repository.deleteAccount())
        assertEquals(AuthResult.WRONG_CREDENTIALS, signIn())
        val error = runCatching { api.sync("Bearer $otherToken", SyncPayload()) }.exceptionOrNull()
        assertEquals(401, (error as retrofit2.HttpException).code())
    }

    private suspend fun signIn(register: Boolean = false) = repository.signIn(email, PASSWORD, register)

    private companion object {
        const val PASSWORD = "password123"
    }
}
