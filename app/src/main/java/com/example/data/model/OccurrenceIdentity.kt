package com.example.data.model

import java.security.MessageDigest

/** A stable identity for a single firing; never use the series ID as a completion target. */
object OccurrenceIdentity {
    fun of(seriesCloudId: String, dueMillis: Long): String {
        require(seriesCloudId.isNotBlank())
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest("$seriesCloudId:$dueMillis".toByteArray(Charsets.UTF_8))
        return "occ_" + bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    fun isOccurrence(id: String) = id.matches(Regex("occ_[a-f0-9]{64}"))
}
