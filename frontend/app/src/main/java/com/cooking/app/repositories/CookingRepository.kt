package com.cooking.app.repositories

import android.content.Context
import com.cooking.app.BuildConfig
import com.cooking.app.models.Filters
import com.cooking.app.network.CookingApi
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

class CookingRepository(context: Context) {
    private val preferences = context.getSharedPreferences("bep_nha_session", Context.MODE_PRIVATE)

    var token: String?
        get() = preferences.getString("access", null)
        set(value) {
            if (value != token) preferences.edit().putString("access", value).remove("fridge_user_id").apply()
        }

    internal suspend fun fridgeUserId(): Long {
        val access = checkNotNull(token)
        val cached = preferences.getLong("fridge_user_id", 0)
        if (cached > 0) return cached
        val userId = api.profile().id
        check(token == access)
        preferences.edit().putLong("fridge_user_id", userId).apply()
        return userId
    }

    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .addInterceptor { chain ->
            val request = chain.request()
            val access = token
            val authenticated = if (!access.isNullOrBlank() && !request.url.encodedPath.startsWith("/api/auth/")) {
                request.newBuilder().header("Authorization", "Bearer $access").build()
            } else request
            val connection = if (request.url.encodedPath.endsWith("/api/recipes/suggestions")) {
                chain.withReadTimeout(85, TimeUnit.SECONDS)
            } else chain
            connection.proceed(authenticated)
        }.build()

    val api: CookingApi = Retrofit.Builder().baseUrl(BuildConfig.API_URL).client(client)
        .addConverterFactory(GsonConverterFactory.create()).build().create(CookingApi::class.java)

    suspend fun recipes(scope: String = "catalog", query: String? = null, filters: Filters = Filters(),
                        sort: String = "new", page: Int = 0) =
        api.recipes(scope, query?.takeIf(String::isNotBlank), filters.category, filters.difficulty,
            filters.min, filters.max, sort, page)
}
