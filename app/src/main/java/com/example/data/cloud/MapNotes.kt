package com.example.data.cloud

import com.example.data.model.Note
import org.json.JSONObject

data class MapPart(val root: String, val index: Int, val revision: Long, val count: Int, val payload: String)

class MapNotes(
    val notes: List<Note> = emptyList(),
    val images: Map<String, List<String>> = emptyMap(),
    val linked: Map<String, Set<String>> = emptyMap()
) {
    fun library(native: List<Note>): List<Note> = buildList {
        addAll(native)
        addAll(notes)
        for ((category, ids) in linked) {
            native.filter { it.category != category && it.cloudId in ids }
                .forEach { add(it.copy(category = category, id = -1)) }
        }
    }
}

fun readMapNotes(parts: List<MapPart>): MapNotes {
    val notes = mutableListOf<Note>()
    val images = mutableMapOf<String, List<String>>()
    val linked = mutableMapOf<String, Set<String>>()
    for ((root, group) in parts.groupBy { it.root }) {
        val ordered = group.sortedBy { it.index }
        if (ordered.withIndex().any { (i,p) -> p.index != i || p.count != group.size ||
                p.revision != ordered.first().revision }) continue
        val map = runCatching { JSONObject(ordered.joinToString("") { it.payload }) }.getOrNull() ?: continue
        val category = map.optString("category").takeIf { it.isNotBlank() } ?: continue
        map.optJSONArray("native")?.let { ids ->
            linked[category] = (0 until ids.length()).map { ids.optString(it) }.filter { it.isNotBlank() }.toSet()
        }
        val items = map.optJSONArray("notes") ?: continue
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val key = "map:$root:" + item.optString("id")
            val media = item.optJSONArray("images")
            images[key] = (0 until (media?.length() ?: 0)).map { media!!.optString(it) }
            notes.add(Note(id = -1, title = item.optString("title").ifBlank { "Sin título" },
                content = item.optString("content"), category = category, createdAtMillis = 0, cloudId = key))
        }
    }
    return MapNotes(notes, images, linked)
}
