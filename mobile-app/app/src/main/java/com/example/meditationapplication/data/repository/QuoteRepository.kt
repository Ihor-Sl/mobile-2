package com.example.meditationapplication.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.meditationapplication.data.remote.QuoteApi
import com.example.meditationapplication.data.remote.QuoteDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import java.io.IOException
import java.time.LocalDate

data class Quote(val text: String, val author: String?)

/** Цитата дня із ZenQuotes. Остання отримана цитата доступна офлайн. */
interface QuoteRepository {
    val quote: Flow<Quote?>

    /** Запитує нову цитату, якщо сьогодні її ще не отримували. */
    suspend fun refresh()
}

private val Context.quoteStore: DataStore<Preferences> by preferencesDataStore(name = "quote")

private object QuoteKeys {
    val TEXT = stringPreferencesKey("text")
    val AUTHOR = stringPreferencesKey("author")
    val DATE = stringPreferencesKey("date")
}

class ZenQuoteRepository(
    context: Context,
    private val api: QuoteApi,
    private val today: () -> LocalDate = LocalDate::now,
) : QuoteRepository {

    private val store = context.applicationContext.quoteStore
    private val preferences = store.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }

    override val quote: Flow<Quote?> = preferences.map { p ->
        p[QuoteKeys.TEXT]?.let { Quote(it, p[QuoteKeys.AUTHOR]) }
    }

    override suspend fun refresh() {
        val date = today().toString()
        if (preferences.first()[QuoteKeys.DATE] == date) return
        val fresh = try {
            api.today().firstOrNull()?.toQuoteOrNull()
        } catch (_: IOException) {
            null
        } catch (_: HttpException) {
            null
        } catch (_: SerializationException) {
            null
        } ?: return
        store.edit { p ->
            p[QuoteKeys.TEXT] = fresh.text
            p[QuoteKeys.DATE] = date
            if (fresh.author != null) p[QuoteKeys.AUTHOR] = fresh.author else p.remove(QuoteKeys.AUTHOR)
        }
    }
}

/** При перевищенні ліміту ZenQuotes повертає службове повідомлення з автором zenquotes.io. */
fun QuoteDto.toQuoteOrNull(): Quote? {
    val author = a.trim()
    if (q.isBlank() || author.equals("zenquotes.io", ignoreCase = true)) return null
    val isUnknown = author.isEmpty() || author.equals("Unknown", ignoreCase = true)
    return Quote(q.trim(), author.takeUnless { isUnknown })
}
