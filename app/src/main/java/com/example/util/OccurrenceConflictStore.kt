package com.example.util

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class OccurrenceConflict(
    val transferId: String,
    val seriesCloudId: String,
    val ownerId: String,
    val reason: String,
    val detectedAtMillis: Long
)

object OccurrenceConflictStore {
    private const val PREFS_NAME = "occurrence_conflicts_prefs"
    private const val KEY_CONFLICTS = "conflicts_json"

    private val lock = Any()
    private val _conflicts = MutableStateFlow<List<OccurrenceConflict>>(emptyList())
    val conflicts: StateFlow<List<OccurrenceConflict>> = _conflicts.asStateFlow()

    @Volatile
    private var loaded = false

    fun load(context: Context): List<OccurrenceConflict> {
        synchronized(lock) {
            if (!loaded) {
                val raw = context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_CONFLICTS, null)
                _conflicts.value = parseJson(raw)
                loaded = true
            }
            return _conflicts.value
        }
    }

    fun record(context: Context, conflict: OccurrenceConflict) {
        synchronized(lock) {
            val current = load(context).filterNot { it.transferId == conflict.transferId }
            val updated = current + conflict
            saveLocked(context, updated)
        }
    }

    fun remove(context: Context, transferId: String) {
        synchronized(lock) {
            val current = load(context)
            val updated = current.filterNot { it.transferId == transferId }
            if (updated.size != current.size) {
                saveLocked(context, updated)
            }
        }
    }

    fun hasConflict(context: Context, transferId: String): Boolean {
        return load(context).any { it.transferId == transferId }
    }

    fun clearForOwner(context: Context, ownerId: String) {
        synchronized(lock) {
            val updated = load(context).filterNot { it.ownerId == ownerId }
            saveLocked(context, updated)
        }
    }

    private fun saveLocked(context: Context, list: List<OccurrenceConflict>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject().apply {
                    put("transferId", item.transferId)
                    put("seriesCloudId", item.seriesCloudId)
                    put("ownerId", item.ownerId)
                    put("reason", item.reason)
                    put("detectedAtMillis", item.detectedAtMillis)
                }
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CONFLICTS, arr.toString())
            .apply()
        _conflicts.value = list
        loaded = true
    }

    private fun parseJson(raw: String?): List<OccurrenceConflict> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val transferId = obj.optString("transferId")
                    val seriesCloudId = obj.optString("seriesCloudId")
                    val ownerId = obj.optString("ownerId")
                    val reason = obj.optString("reason")
                    val detectedAtMillis = obj.optLong("detectedAtMillis", 0L)
                    if (transferId.isNotBlank() && seriesCloudId.isNotBlank()) {
                        add(
                            OccurrenceConflict(
                                transferId = transferId,
                                seriesCloudId = seriesCloudId,
                                ownerId = ownerId,
                                reason = reason,
                                detectedAtMillis = detectedAtMillis
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
}
