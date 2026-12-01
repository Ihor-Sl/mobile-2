package com.example.meditationapplication

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.meditationapplication.data.db.AppDatabase
import com.example.meditationapplication.data.db.FavoriteEntity
import com.example.meditationapplication.data.db.SessionEntity
import com.example.meditationapplication.data.model.SessionType
import com.example.meditationapplication.data.remote.AuthRequest
import com.example.meditationapplication.data.remote.AuthResponse
import com.example.meditationapplication.data.remote.FavoriteDto
import com.example.meditationapplication.data.remote.MeditationApi
import com.example.meditationapplication.data.remote.SessionDto
import com.example.meditationapplication.data.remote.SyncPayload
import com.example.meditationapplication.data.repository.AuthResult
import com.example.meditationapplication.data.repository.DeleteAccountResult
import com.example.meditationapplication.data.repository.LogoutResult
import com.example.meditationapplication.data.repository.RemoteAccountRepository
import com.example.meditationapplication.data.repository.SyncResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerializationException
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.util.UUID

/** Правила синхронізації: справжні Room і DataStore, підмінено лише сервер. */
@RunWith(AndroidJUnit4::class)
class AccountRepositoryTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val api = FakeApi()
    private var syncRequests = 0
    private val repository = RemoteAccountRepository(context, api, database, { syncRequests++ })

    @Before
    fun setUp() = runBlocking<Unit> { repository.logout(force = true) }

    @After
    fun tearDown() = runBlocking<Unit> {
        repository.logout(force = true)
        database.close()
    }

    @Test
    fun guestProgressIsSentOnSignIn() = runBlocking {
        val session = session()
        database.sessionDao().insert(session)
        database.favoriteDao().upsert(FavoriteEntity("deep_sleep", addedAt = 10))

        assertEquals(AuthResult.SUCCESS, signIn())

        assertEquals(listOf(session.uuid), api.received.single().sessions.map { it.uuid })
        assertTrue(database.sessionDao().getUnsynced().isEmpty())
        assertTrue(database.favoriteDao().getUnsynced().isEmpty())
        assertEquals("me@example.com", repository.account.first()?.email)
    }

    @Test
    fun guestDoesNotCallServer() = runBlocking {
        database.sessionDao().insert(session())
        assertEquals(SyncResult.NOT_SIGNED_IN, repository.sync())
        assertTrue(api.received.isEmpty())
    }

    @Test
    fun serverDataIsMergedWithoutDuplicates() = runBlocking {
        signIn()
        val remote = SessionDto(UUID.randomUUID().toString(), SessionType.TIMER, null, 1000, 300)
        api.response = SyncPayload(
            sessions = listOf(remote),
            favorites = listOf(FavoriteDto("focus_5", addedAt = 1, updatedAt = 1)),
        )
        repeat(2) { assertEquals(SyncResult.SUCCESS, repository.sync()) }
        assertEquals(1, database.sessionDao().observeRecent(10).first().size)
        assertEquals(listOf("focus_5"), database.favoriteDao().observeIds().first())
    }

    @Test
    fun remoteDeletionRemovesFavorite() = runBlocking {
        signIn()
        database.favoriteDao().upsert(FavoriteEntity("focus_5", addedAt = 1, synced = true))
        api.response = SyncPayload(favorites = listOf(FavoriteDto("focus_5", 1, updatedAt = 5, deletedAt = 5)))
        repository.sync()
        assertTrue(database.favoriteDao().observeIds().first().isEmpty())
    }

    @Test
    fun changeMadeDuringRequestIsNotOverwritten() = runBlocking {
        signIn()
        database.favoriteDao().upsert(FavoriteEntity("focus_5", addedAt = 1))
        api.response = SyncPayload(favorites = listOf(FavoriteDto("focus_5", addedAt = 1, updatedAt = 1)))
        api.duringSync = {
            database.favoriteDao().upsert(FavoriteEntity("focus_5", addedAt = 1, updatedAt = 2, deletedAt = 2))
        }
        repository.sync()
        assertEquals(2L, database.favoriteDao().get("focus_5")?.deletedAt)
        assertEquals(1, database.favoriteDao().getUnsynced().size)
    }

    @Test
    fun networkAndServerErrorsAreRetried() = runBlocking {
        signIn()
        for (error in listOf(IOException(), http(500), http(503))) {
            api.error = error
            assertEquals(SyncResult.RETRY, repository.sync())
        }
        assertFalse(repository.account.first()!!.isSessionExpired)
    }

    @Test
    fun rejectedDataIsNotRetried() = runBlocking {
        signIn()
        for (error in listOf(http(400), SerializationException())) {
            api.error = error
            assertEquals(SyncResult.FAILED, repository.sync())
        }
    }

    @Test
    fun expiredTokenKeepsDataAndEmail() = runBlocking {
        signIn()
        database.sessionDao().insert(session())
        api.error = http(401)
        assertEquals(SyncResult.UNAUTHORIZED, repository.sync())
        assertTrue(repository.account.first()!!.isSessionExpired)
        assertEquals(1, database.sessionDao().getUnsynced().size)
    }

    @Test
    fun signInErrorsAreMapped() = runBlocking {
        val expected = mapOf(
            http(400) to AuthResult.INVALID_FORMAT,
            http(401) to AuthResult.WRONG_CREDENTIALS,
            http(409) to AuthResult.EMAIL_TAKEN,
            http(429) to AuthResult.TOO_MANY_ATTEMPTS,
            http(503) to AuthResult.SERVER_UNAVAILABLE,
            IOException() to AuthResult.SERVER_UNAVAILABLE,
            SerializationException() to AuthResult.SERVER_UNAVAILABLE,
        )
        expected.forEach { (error, result) ->
            api.error = error
            assertEquals(result, signIn())
        }
        assertNull(repository.account.first())
    }

    @Test
    fun failedFirstSyncIsScheduled() = runBlocking {
        api.syncError = IOException()
        assertEquals(AuthResult.SUCCESS, signIn())
        assertEquals(1, syncRequests)
    }

    @Test
    fun logoutKeepsUnsyncedDataUntilForced() = runBlocking {
        signIn()
        database.sessionDao().insert(session())
        api.error = IOException()
        assertEquals(LogoutResult.HAS_UNSYNCED, repository.logout())
        assertEquals(1, database.sessionDao().getUnsynced().size)
        assertEquals("me@example.com", repository.account.first()?.email)

        assertEquals(LogoutResult.DONE, repository.logout(force = true))
        assertTrue(database.sessionDao().getUnsynced().isEmpty())
        assertNull(repository.account.first())
    }

    @Test
    fun deletedAccountIsRemovedFromDevice() = runBlocking {
        signIn()
        database.sessionDao().insert(session())
        assertEquals(DeleteAccountResult.DONE, repository.deleteAccount())
        assertTrue(api.isDeleted)
        assertTrue(database.sessionDao().observeRecent(10).first().isEmpty())
        assertNull(repository.account.first())
    }

    @Test
    fun failedDeletionKeepsAccountAndData() = runBlocking {
        signIn()
        database.sessionDao().insert(session())
        for (error in listOf(IOException(), http(503))) {
            api.error = error
            assertEquals(DeleteAccountResult.FAILED, repository.deleteAccount())
        }
        assertEquals(1, database.sessionDao().getUnsynced().size)
        assertFalse(repository.account.first()!!.isSessionExpired)

        api.error = http(401)
        assertEquals(DeleteAccountResult.UNAUTHORIZED, repository.deleteAccount())
        assertTrue(repository.account.first()!!.isSessionExpired)
        assertEquals(1, database.sessionDao().getUnsynced().size)
    }

    private suspend fun signIn() = repository.signIn(" me@example.com ", "password123", register = false)

    private fun session() = SessionEntity(
        type = SessionType.TIMER,
        meditationId = null,
        startedAt = 1000,
        durationSec = 300,
        uuid = UUID.randomUUID().toString(),
    )

    private fun http(code: Int) = HttpException(Response.error<Unit>(code, "".toResponseBody()))

    private class FakeApi : MeditationApi {
        val received = mutableListOf<SyncPayload>()
        var response = SyncPayload()
        var error: Exception? = null
        var syncError: Exception? = null
        var duringSync: suspend () -> Unit = {}
        var isDeleted = false

        override suspend fun register(body: AuthRequest) = login(body)

        override suspend fun login(body: AuthRequest): AuthResponse {
            error?.let { throw it }
            return AuthResponse("token", body.email)
        }

        override suspend fun sync(authorization: String, body: SyncPayload): SyncPayload {
            assertEquals("Bearer token", authorization)
            (error ?: syncError)?.let { throw it }
            received += body
            duringSync()
            // Сервер завжди повертає і щойно отримані записи
            return response.copy(
                sessions = body.sessions + response.sessions,
                favorites = response.favorites.ifEmpty { body.favorites },
            )
        }

        override suspend fun deleteAccount(authorization: String) {
            error?.let { throw it }
            isDeleted = true
        }
    }
}
