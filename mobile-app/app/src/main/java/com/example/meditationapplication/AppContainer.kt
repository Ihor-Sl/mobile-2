package com.example.meditationapplication

import android.content.Context
import com.example.meditationapplication.data.catalog.MeditationCatalog
import com.example.meditationapplication.data.db.AppDatabase
import com.example.meditationapplication.data.remote.Network
import com.example.meditationapplication.data.repository.AccountRepository
import com.example.meditationapplication.data.repository.DataStoreSettingsRepository
import com.example.meditationapplication.data.repository.MeditationRepository
import com.example.meditationapplication.data.repository.OfflineMeditationRepository
import com.example.meditationapplication.data.repository.QuoteRepository
import com.example.meditationapplication.data.repository.RemoteAccountRepository
import com.example.meditationapplication.data.repository.RoomSessionRepository
import com.example.meditationapplication.data.repository.SessionRepository
import com.example.meditationapplication.data.repository.SettingsRepository
import com.example.meditationapplication.data.repository.ZenQuoteRepository
import com.example.meditationapplication.service.AudioPlayer
import com.example.meditationapplication.service.ReminderScheduler
import com.example.meditationapplication.service.SyncScheduler

/** Створює залежності додатка. Екземпляр зберігається в [MeditationApp]. */
class AppContainer(private val context: Context) {

    private val database: AppDatabase by lazy { AppDatabase.create(context) }

    val syncScheduler: SyncScheduler by lazy { SyncScheduler(context) }

    val meditationRepository: MeditationRepository by lazy {
        OfflineMeditationRepository(
            catalog = MeditationCatalog(context.assets),
            favoriteDao = database.favoriteDao(),
            onChanged = syncScheduler::request,
        )
    }

    val sessionRepository: SessionRepository by lazy {
        RoomSessionRepository(database.sessionDao(), onChanged = syncScheduler::request)
    }

    val accountRepository: AccountRepository by lazy {
        RemoteAccountRepository(context, Network.meditationApi(), database, syncScheduler::request)
    }

    val quoteRepository: QuoteRepository by lazy {
        ZenQuoteRepository(context, Network.quoteApi())
    }

    val settingsRepository: SettingsRepository by lazy {
        DataStoreSettingsRepository(context)
    }

    val reminderScheduler: ReminderScheduler by lazy { ReminderScheduler(context) }

    /** Кожна ViewModel отримує власний плеєр і звільняє його в onCleared(). */
    fun createAudioPlayer(handleAudioFocus: Boolean = true) = AudioPlayer(context, handleAudioFocus)

    val appVersion: String by lazy {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull() ?: "1.0"
    }
}
