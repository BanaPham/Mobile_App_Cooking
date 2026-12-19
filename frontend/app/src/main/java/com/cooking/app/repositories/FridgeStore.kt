package com.cooking.app.repositories

import android.content.Context
import com.google.gson.Gson
import com.cooking.app.utils.FridgeReminder
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit

internal data class FridgeItem(val id: String, val name: String, val expiresOn: Int?)

internal class FridgeStore(private val context: Context, userId: Long) {
    private val preferences = context.getSharedPreferences("bep_nha_fridge", Context.MODE_PRIVATE)
    private val key = "items_$userId"
    private val gson = Gson()

    fun load(): List<FridgeItem> = preferences.getString(key, null)?.let {
        gson.fromJson(it, Array<FridgeItem>::class.java)?.toList()
    }.orEmpty()

    fun save(items: List<FridgeItem>) {
        preferences.edit().putString(key, gson.toJson(items)).apply()
        FridgeReminder(context).schedule()
    }

    companion object {
        const val CAPACITY = 12

        fun dateKey(date: Calendar): Int = date.get(Calendar.YEAR) * 10000 +
            (date.get(Calendar.MONTH) + 1) * 100 + date.get(Calendar.DAY_OF_MONTH)

        fun dateLabel(date: Int): String = "${date % 100}/${date / 100 % 100}/${date / 10000}"

        fun today(): Int = dateKey(Calendar.getInstance())

        fun daysUntil(date: Int): Long {
            fun utcDay(key: Int): Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(key / 10000, key / 100 % 100 - 1, key % 100)
            }.timeInMillis
            return TimeUnit.MILLISECONDS.toDays(utcDay(date) - utcDay(today()))
        }
    }
}
