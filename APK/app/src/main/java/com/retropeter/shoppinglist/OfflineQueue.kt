package com.retropeter.shoppinglist

import io.ktor.client.plugins.ResponseException

/** What a flush tells the user: duplicates the server skipped, changes it refused, a photo not remembered. */
data class SyncReport(val skipped: Int = 0, val dropped: Int = 0, val photoLimit: Boolean = false) {
    operator fun plus(other: SyncReport) =
        SyncReport(skipped + other.skipped, dropped + other.dropped, photoLimit || other.photoLimit)
}

/**
 * The saved copy of the open list and the changes made on this phone that
 * the server does not have yet. Every change is written to [store] at once,
 * so it survives the app being closed. A local list has no server: its
 * changes become part of the saved copy right away.
 */
internal class OfflineQueue(private val store: OfflineStore) {
    var snapshot: OfflineSnapshot? = null
        private set
    var ops: List<PendingOp> = emptyList()
        private set
    private var nextClientId = -1L
    private var owner: ListIdentity? = null

    /** Loads the saved copy of [identity], once per list. False = already loaded. */
    fun load(identity: ListIdentity): Boolean {
        if (owner == identity) return false
        owner = identity
        val saved = store.load(identity)
        snapshot = saved?.snapshot
        ops = saved?.ops.orEmpty()
        nextClientId = saved?.nextClientId ?: -1L
        // Not on every change: a removed photo stays for "undo" while the list is open.
        keepPhotos()
        return true
    }

    /** List closed: forget it in memory (the saved copy stays). */
    fun reset() {
        owner = null
        snapshot = null
        ops = emptyList()
    }

    /** A new temporary (negative) id for an item or photo added offline. */
    fun newClientId(): Long = nextClientId--

    /** The list as the user sees it: the saved copy plus the changes not sent yet. */
    fun view(name: String): OfflineSnapshot = PendingOps.apply(snapshot ?: OfflineSnapshot(name, emptyList()), ops)

    fun change(change: (List<PendingOp>) -> List<PendingOp>) {
        ops = change(ops)
        if (owner?.isLocal == true) {
            snapshot = LocalLists.commit(snapshot ?: OfflineSnapshot("", emptyList()), ops)
            ops = emptyList()
        }
        save()
    }

    fun received(list: ListResponse) {
        snapshot = OfflineSnapshot(list.name, list.items, list.photos, list.revision)
        save()
        keepPhotos()
    }

    /**
     * Sends the pending changes in order while [isCurrent]. Stops at the
     * first connection problem (the rest stays queued); changes the server
     * refuses are dropped. [onSent] gets the number still pending after each
     * change; [report] runs at the end in any case.
     */
    suspend fun flush(
        client: ShoppingListClient,
        isCurrent: () -> Boolean,
        onSent: (pending: Int) -> Unit,
        report: (SyncReport) -> Unit,
    ) {
        var total = SyncReport()
        try {
            while (isCurrent()) {
                val op = ops.firstOrNull() ?: break
                total += tryOrElse({
                    send(client, op)
                }) { e ->
                    if (!isRefused(e)) throw e
                    // An item someone else already removed is not worth a message.
                    SyncReport(dropped = if (op is PendingOp.Delete) 0 else 1)
                }
                val index = ops.indexOf(op)
                if (index >= 0) ops = ops.filterIndexed { i, _ -> i != index }
                save()
                onSent(ops.size)
            }
        } finally {
            report(total)
        }
    }

    /** One change, sent to the server. */
    private suspend fun send(client: ShoppingListClient, op: PendingOp): SyncReport {
        when (op) {
            is PendingOp.Add -> {
                val result = client.add(op.text, op.author)
                if (op.done && result.skipped == 0) {
                    val key = op.text.trim().lowercase()
                    client.list().items.firstOrNull {
                        it.photo == null && (it.text.trim().lowercase() == key || it.displayText.trim().lowercase() == key)
                    }?.let { client.setDone(it.id, true) }
                }
                return SyncReport(skipped = result.skipped)
            }
            is PendingOp.AddPhoto -> return sendPhoto(client, op)
            is PendingOp.AddWithPhoto -> {
                val result = client.addWithPhoto(op.photo.id, op.text, op.author)
                if (op.done) result.created.firstOrNull()?.let { client.setDone(it.id, true) }
                return SyncReport(skipped = result.skipped)
            }
            is PendingOp.SetDone -> client.setDone(op.itemId, op.done)
            is PendingOp.Edit -> try {
                client.update(op.itemId, op.text, op.persist)
            } catch (e: PhotoLimitException) {
                // The text change belongs to the same PATCH: save it alone.
                if (op.text != null) client.update(op.itemId, op.text, persist = null)
                return SyncReport(photoLimit = true)
            }
            is PendingOp.Delete -> client.delete(op.itemId)
            PendingOp.ClearDone -> client.clearDone()
            is PendingOp.Move -> client.move(op.itemId, op.after)
            is PendingOp.Rename -> client.renameList(op.name)
            is PendingOp.Relabel -> client.relabelPhoto(op.photoId, op.label)
            is PendingOp.Forget -> client.forgetPhoto(op.photoId)
        }
        return SyncReport()
    }

    /**
     * Uploads the photo, then its thumbnail (not fatal: without one the
     * server serves the full image). The saved copy and later changes take
     * the server's name and id.
     */
    private suspend fun sendPhoto(client: ShoppingListClient, op: PendingOp.AddPhoto): SyncReport {
        val identity = owner ?: return SyncReport()
        val jpeg = store.photo(identity, op.photo.name, thumb = false) ?: return SyncReport(dropped = 1)
        val result = client.addPhoto(jpeg, op.text, op.author, persist = op.remember)
        val created = result.created.firstOrNull()
        val ref = created?.photo
        if (created != null && ref != null) {
            val thumb = store.photo(identity, op.photo.name, thumb = true)?.let { bytes ->
                tryOrElse({ client.uploadThumbnail(ref.id, bytes); true }) { _ -> false }
            } ?: false
            store.renamePhoto(identity, op.photo.name, ref.name)
            ops = PendingOps.resolvePhoto(ops, op.photo.id, ref.copy(thumb = thumb))
            if (op.removed) client.delete(created.id) else if (op.done) client.setDone(created.id, true)
        }
        return SyncReport(skipped = result.skipped, photoLimit = result.photoLimitReached)
    }

    private fun save() {
        val identity = owner ?: return
        store.save(identity, OfflineList(snapshot, ops, nextClientId))
    }

    private fun keepPhotos() {
        val identity = owner ?: return
        store.keepPhotos(identity, PendingOps.photoNames(snapshot, ops))
    }

    /** The server refused this change for good (not a connection problem). */
    private fun isRefused(e: Exception): Boolean {
        if (e is PhotoNotFoundException || e is PhotoLimitException) return true
        if (e is ListNotFoundException) return false
        val status = (e as? ResponseException)?.response?.status?.value ?: return false
        return status in 400..499 && status != 408 && status != 429
    }
}
