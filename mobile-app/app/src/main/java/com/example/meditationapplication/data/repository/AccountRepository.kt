package com.example.meditationapplication.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.withTransaction
import com.example.meditationapplication.data.db.AppDatabase
import com.example.meditationapplication.data.remote.AuthRequest
import com.example.meditationapplication.data.remote.MeditationApi
import com.example.meditationapplication.data.remote.SyncPayload
import com.example.meditationapplication.data.remote.toDto
import com.example.meditationapplication.data.remote.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import java.io.IOException

/** Вхід необов'язковий: null означає режим гостя. */
data class Account(
    val email: String,
    /** Токен недійсний: дані на пристрої збережені, потрібно увійти в цей самий акаунт. */
    val isSessionExpired: Boolean,
    val lastSyncAt: Long?,
)

enum class AuthResult {
    SUCCESS, EMAIL_TAKEN, WRONG_CREDENTIALS, INVALID_FORMAT, TOO_MANY_ATTEMPTS, SERVER_UNAVAILABLE
}
enum class SyncResult { SUCCESS, NOT_SIGNED_IN, UNAUTHORIZED, RETRY, FAILED }
enum class LogoutResult { DONE, HAS_UNSYNCED }
enum class DeleteAccountResult { DONE, UNAUTHORIZED, FAILED }

/** Акаунт і синхронізація локальної БД із сервером. */
interface AccountRepository {
    val account: Flow<Account?>

    suspend fun signIn(email: String, password: String, register: Boolean): AuthResult

    suspend fun sync(): SyncResult

    /** Без [force] не видаляє дані, якщо частину не вдалося відправити на сервер. */
    suspend fun logout(force: Boolean = false): LogoutResult

    /** Видаляє акаунт на сервері, а після успіху — його дані на пристрої. */
    suspend fun deleteAccount(): DeleteAccountResult
}

private val Context.authStore: DataStore<Preferences> by preferencesDataStore(name = "auth")

private object AuthKeys {
    val TOKEN = stringPreferencesKey("token")
    val EMAIL = stringPreferencesKey("email")
    val LAST_SYNC = longPreferencesKey("last_sync")
}

class RemoteAccountRepository(
    context: Context,
    private val api: MeditationApi,
    private val database: AppDatabase,
    private val requestSync: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : AccountRepository {

    private val store = context.applicationContext.authStore
    private val sessionDao = database.sessionDao()
    private val favoriteDao = database.favoriteDao()

    /** Синхронізація, вхід і вихід не виконуються одночасно. */
    private val mutex = Mutex()

    override val account: Flow<Account?> = store.data.map { p ->
        p[AuthKeys.EMAIL]?.let { email ->
            Account(email, isSessionExpired = p[AuthKeys.TOKEN] == null, lastSyncAt = p[AuthKeys.LAST_SYNC])
        }
    }

    override suspend fun signIn(email: String, password: String, register: Boolean): AuthResult =
        mutex.withLock {
            val request = AuthRequest(email.trim(), password)
            val response = try {
                if (register) api.register(request) else api.login(request)
            } catch (e: HttpException) {
                return@withLock when (e.code()) {
                    400 -> AuthResult.INVALID_FORMAT
                    401 -> AuthResult.WRONG_CREDENTIALS
                    409 -> AuthResult.EMAIL_TAKEN
                    429 -> AuthResult.TOO_MANY_ATTEMPTS
                    else -> AuthResult.SERVER_UNAVAILABLE
                }
            } catch (_: IOException) {
                return@withLock AuthResult.SERVER_UNAVAILABLE
            } catch (_: SerializationException) {
                return@withLock AuthResult.SERVER_UNAVAILABLE
            }
            store.edit {
                it[AuthKeys.TOKEN] = response.token
                it[AuthKeys.EMAIL] = response.email
            }
            // Гостьовий прогрес переходить в акаунт під час першої синхронізації
            if (syncLocked() == SyncResult.RETRY) requestSync()
            AuthResult.SUCCESS
        }

    override suspend fun sync(): SyncResult = mutex.withLock { syncLocked() }

    override suspend fun logout(force: Boolean): LogoutResult = mutex.withLock {
        if (!force) syncLocked()
        // Перевірка і очищення в одній транзакції: нова сесія не зникне між ними
        val isCleared = database.withTransaction {
            val hasUnsynced = sessionDao.getUnsynced().isNotEmpty() || favoriteDao.getUnsynced().isNotEmpty()
            if (hasUnsynced && !force) {
                false
            } else {
                sessionDao.clear()
                favoriteDao.clear()
                true
            }
        }
        if (!isCleared) return@withLock LogoutResult.HAS_UNSYNCED
        store.edit { it.clear() }
        LogoutResult.DONE
    }

    override suspend fun deleteAccount(): DeleteAccountResult = mutex.withLock {
        val token = store.data.first()[AuthKeys.TOKEN]
            ?: return@withLock DeleteAccountResult.UNAUTHORIZED
        try {
            api.deleteAccount("Bearer $token")
        } catch (e: HttpException) {
            if (e.code() != 401) return@withLock DeleteAccountResult.FAILED
            store.edit { it.remove(AuthKeys.TOKEN) }
            return@withLock DeleteAccountResult.UNAUTHORIZED
        } catch (_: IOException) {
            return@withLock DeleteAccountResult.FAILED
        }
        database.withTransaction {
            sessionDao.clear()
            favoriteDao.clear()
        }
        store.edit { it.clear() }
        DeleteAccountResult.DONE
    }

    private suspend fun syncLocked(): SyncResult {
        val token = store.data.first()[AuthKeys.TOKEN] ?: return SyncResult.NOT_SIGNED_IN
        val sessions = sessionDao.getUnsynced()
        val favorites = favoriteDao.getUnsynced()
        val remote = try {
            api.sync("Bearer $token", SyncPayload(sessions.map { it.toDto() }, favorites.map { it.toDto() }))
        } catch (e: HttpException) {
            if (e.code() == 401) {
                store.edit { it.remove(AuthKeys.TOKEN) }
                return SyncResult.UNAUTHORIZED
            }
            return if (e.code() >= 500) SyncResult.RETRY else SyncResult.FAILED
        } catch (_: IOException) {
            return SyncResult.RETRY
        } catch (_: SerializationException) {
            return SyncResult.FAILED
        }

        database.withTransaction {
            sessionDao.insertIgnoringExisting(remote.sessions.map { it.toEntity() })
            // SQLite обмежує кількість параметрів в одному запиті
            sessions.map { it.uuid }.chunked(500).forEach { sessionDao.markSynced(it) }
            // Зміна, зроблена під час запиту, новіша за відповідь і лишається несинхронізованою
            remote.favorites.forEach { favorite ->
                val local = favoriteDao.get(favorite.meditationId)
                if (local == null || favorite.updatedAt >= local.updatedAt) {
                    favoriteDao.upsert(favorite.toEntity())
                }
            }
        }
        store.edit { it[AuthKeys.LAST_SYNC] = clock() }
        return SyncResult.SUCCESS
    }
}
