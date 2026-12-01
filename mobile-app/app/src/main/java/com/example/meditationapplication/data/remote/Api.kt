package com.example.meditationapplication.data.remote

import com.example.meditationapplication.BuildConfig
import com.example.meditationapplication.data.db.FavoriteEntity
import com.example.meditationapplication.data.db.SessionEntity
import com.example.meditationapplication.data.model.SessionType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import java.util.concurrent.TimeUnit

@Serializable
data class AuthRequest(val email: String, val password: String)

@Serializable
data class AuthResponse(val token: String, val email: String)

@Serializable
data class SessionDto(
    val uuid: String,
    val type: SessionType,
    val meditationId: String? = null,
    val startedAt: Long,
    val durationSec: Int,
)

@Serializable
data class FavoriteDto(
    val meditationId: String,
    val addedAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

@Serializable
data class SyncPayload(
    val sessions: List<SessionDto> = emptyList(),
    val favorites: List<FavoriteDto> = emptyList(),
)

/** Відповідь ZenQuotes: q — текст цитати, a — автор. */
@Serializable
data class QuoteDto(val q: String, val a: String)

/** Власний бекенд (backend/). */
interface MeditationApi {
    @POST("auth/register")
    suspend fun register(@Body body: AuthRequest): AuthResponse

    @POST("auth/login")
    suspend fun login(@Body body: AuthRequest): AuthResponse

    @POST("sync")
    suspend fun sync(@Header("Authorization") authorization: String, @Body body: SyncPayload): SyncPayload

    @DELETE("account")
    suspend fun deleteAccount(@Header("Authorization") authorization: String)
}

/** Сторонній сервіс ZenQuotes: додаток звертається до нього напряму. */
interface QuoteApi {
    @GET("api/today")
    suspend fun today(): List<QuoteDto>
}

object Network {
    private const val QUOTES_URL = "https://zenquotes.io/"

    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private fun retrofit(baseUrl: String) = Retrofit.Builder()
        .baseUrl(baseUrl)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

    fun meditationApi(): MeditationApi = retrofit(BuildConfig.BACKEND_URL).create(MeditationApi::class.java)

    fun quoteApi(): QuoteApi = retrofit(QUOTES_URL).create(QuoteApi::class.java)
}

fun SessionEntity.toDto() = SessionDto(uuid, type, meditationId, startedAt, durationSec)

fun SessionDto.toEntity() = SessionEntity(
    type = type,
    meditationId = meditationId,
    startedAt = startedAt,
    durationSec = durationSec,
    uuid = uuid,
    synced = true,
)

fun FavoriteEntity.toDto() = FavoriteDto(meditationId, addedAt, updatedAt, deletedAt)

fun FavoriteDto.toEntity() = FavoriteEntity(
    meditationId = meditationId,
    addedAt = addedAt,
    updatedAt = updatedAt,
    deletedAt = deletedAt,
    synced = true,
)
