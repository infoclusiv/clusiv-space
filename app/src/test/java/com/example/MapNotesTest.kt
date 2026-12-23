package com.example

import com.example.data.cloud.MapPart
import com.example.data.cloud.readMapNotes
import com.example.data.model.Note
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MapNotesTest {
    @Test fun mergesWithoutDuplicatingLinkedNotes() {
        val first = MapPart("root",0,3,2,"""{"category":"Carro","native":["a","b"],""")
        val last = MapPart("root",1,3,2,""" "notes":[{"id":"x","title":"Map","content":"Texto","images":["image"]}]}""")
        assertTrue(readMapNotes(listOf(first)).notes.isEmpty())
        assertTrue(readMapNotes(listOf(first,last.copy(revision=2))).notes.isEmpty())
        val map = readMapNotes(listOf(last,first))
        val note = Note(id=1,title="Normal",content="",category="Carro",cloudId="a")
        val all = map.library(listOf(note,note.copy(id=2,category="General",cloudId="b")))
        assertEquals(3,all.count { it.category=="Carro" })
        assertEquals(1,all.count { it.category=="General" })
        assertEquals(listOf("image"),map.images[map.notes.single().cloudId])
        assertEquals("Texto",map.notes.single().content)
    }
}
