package com.retropeter.shoppinglist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalListsTest {
    @Test fun committedChangesGetFinalIdsAndKeepPhotosConsistent() {
        val snapshot = OfflineSnapshot("Home", listOf(Item(3, "Milk")))
        val photo = PhotoRef(-2, "local-1", thumb = true)
        val ops = listOf(
            PendingOp.Add(-1, "Eggs", "Alex"),
            PendingOp.AddPhoto(-3, photo, "Cheese", "Alex", remember = true),
        )
        val committed = LocalLists.commit(snapshot, ops)
        assertTrue(committed.items.all { it.id > 0 })
        assertEquals(listOf("Milk", "Eggs", "Cheese"), committed.items.map { it.text })
        val photoId = committed.items.last().photo!!.id
        assertTrue(photoId > 0)
        assertEquals(photoId, committed.photos.single().id)
        assertEquals(committed.items.map { it.id }.distinct().size, committed.items.size)
    }

    @Test fun rebuildingOnAServerSendsEachPhotoOnce() {
        val shared = PhotoRef(5, "local-1", thumb = true)
        val snapshot = OfflineSnapshot(
            "Home",
            listOf(
                Item(1, "Milk", done = true, author = "Alex"),
                Item(2, "Cheese", photo = shared),
                Item(3, "More cheese", photo = shared),
            ),
            listOf(LibraryPhoto(5, "local-1", "Cheese", thumb = true), LibraryPhoto(6, "local-2", "Bread")),
        )
        var next = -1L
        val ops = LocalLists.recreate(snapshot) { next-- }
        assertEquals(PendingOp.Add(-1, "Milk", "Alex", done = true), ops[0])
        val upload = ops[1] as PendingOp.AddPhoto
        assertEquals("local-1", upload.photo.name)
        assertTrue(upload.remember)
        assertTrue(PendingOps.isTemp(upload.photo.id))
        val reuse = ops[2] as PendingOp.AddWithPhoto
        assertEquals(upload.photo.id, reuse.photo.id)
        val unused = ops[3] as PendingOp.AddPhoto
        assertEquals("local-2", unused.photo.name)
        assertTrue(unused.removed && unused.remember)
        assertEquals(4, ops.size)
    }
}
