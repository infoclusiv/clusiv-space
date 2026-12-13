package com.example

import android.app.Application
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.ReminderDatabase
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PrivateRecoveryMigrationRobolectricTest {
    // Opt-in only: never use a production device or a Firebase client here.
    @Test
    fun migratePrivateV10CopyWithoutChangingRecords() {
        val path = System.getenv("CLUSIV_RECOVERY_DB")
        assumeTrue("Private recovery copy not supplied", !path.isNullOrBlank())
        val source = File(requireNotNull(path))
        assertTrue("Private SQLite copy not found", source.isFile)
        val originalDigest = digest(source)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "recovery-" + UUID.randomUUID() + ".db"
        val target = context.getDatabasePath(name)
        target.parentFile?.mkdirs()
        source.copyTo(target, overwrite = false)
        try {
            val before = SQLiteDatabase.openDatabase(target.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                assertEquals("Expected source schema 10", 10, db.version)
                listOf("reminders", "notes").associateWith { table ->
                    db.rawQuery("SELECT * FROM " + table + " ORDER BY id", null).use { snapshot(it) }
                }
            }
            val room = Room.databaseBuilder(context, ReminderDatabase::class.java, name)
                .addMigrations(ReminderDatabase.MIGRATION_10_11)
                .allowMainThreadQueries()
                .build()
            try {
                val db = room.openHelper.writableDatabase
                assertEquals(11, db.version)
                for ((table, rows) in before) {
                    val after = db.query("SELECT * FROM " + table + " ORDER BY id").use { snapshot(it) }
                    assertTrue("Rows or columns changed in " + table, rows == after)
                    println("Preserved " + table + ": " + rows.first + " records")
                }
                db.query("SELECT COUNT(*) FROM occurrence_transfers").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(0, it.getInt(0))
                }
                db.query("PRAGMA integrity_check").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("ok", it.getString(0))
                    assertFalse(it.moveToNext())
                }
            } finally {
                room.close()
            }
            assertTrue("Original private copy changed", originalDigest == digest(source))
            println("ROOM 10 -> 11: PASSED; original copy unchanged")
        } finally {
            context.deleteDatabase(name)
        }
    }

    // Hash every cell with explicit type and length; do not print any private data.
    private fun snapshot(cursor: Cursor): Pair<Int, String> {
        val md = MessageDigest.getInstance("SHA-256")
        fun add(value: ByteArray) {
            md.update(java.nio.ByteBuffer.allocate(4).putInt(value.size).array())
            md.update(value)
        }
        cursor.columnNames.forEach { add(it.toByteArray(Charsets.UTF_8)) }
        var count = 0
        while (cursor.moveToNext()) {
            count++
            for (i in 0 until cursor.columnCount) {
                val type = cursor.getType(i)
                md.update(type.toByte())
                when (type) {
                    Cursor.FIELD_TYPE_NULL -> add(byteArrayOf())
                    Cursor.FIELD_TYPE_BLOB -> add(cursor.getBlob(i))
                    else -> add(cursor.getString(i).toByteArray(Charsets.UTF_8))
                }
            }
        }
        return count to md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun digest(file: File): String = MessageDigest.getInstance("SHA-256")
        .digest(file.readBytes()).joinToString("") { "%02x".format(it) }
}
