package com.example.util

import android.content.Context

object CategoryPauses {
    private fun preferences(context: Context) =
        context.getSharedPreferences("category_pauses", Context.MODE_PRIVATE)

    fun read(context: Context, uid: String? = AccountSwitchGuard.activeCloudUid(context)): Set<String> =
        uid?.let { preferences(context).getStringSet(it, emptySet()) }.orEmpty()

    fun save(context: Context, uid: String, names: Set<String>) {
        preferences(context).edit().putStringSet(uid, names).apply()
    }

    fun paused(category: String, names: Set<String>) = category.ifBlank { "General" } in names
}
