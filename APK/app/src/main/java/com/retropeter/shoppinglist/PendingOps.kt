package com.retropeter.shoppinglist

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A change made on this phone. On a server list it waits until the server
 * has it (offline or not yet sent); the queue is sent in order as soon as
 * the server answers. On a local list it is applied at once.
 * Every operation is safe to repeat: setting "done" is absolute, and the
 * server skips an item that is already on the list.
 * Ids below zero are temporary: the item or photo is not on the server yet.
 */
@Serializable
sealed interface PendingOp {
    /** New item. [clientId] is negative: a temporary id until the server assigns one. */
    @Serializable
    @SerialName("add")
    data class Add(val clientId: Long, val text: String, val author: String, val done: Boolean = false) : PendingOp

    /**
     * New item with a photo taken on this phone; its JPEG waits in the
     * [OfflineStore] under [PhotoRef.name]. [removed]: the item was deleted
     * before it was sent, only the remembered photo stays.
     */
    @Serializable
    @SerialName("photo")
    data class AddPhoto(
        val clientId: Long,
        val photo: PhotoRef,
        val text: String,
        val author: String,
        val remember: Boolean,
        val done: Boolean = false,
        val removed: Boolean = false,
    ) : PendingOp

    /** New item with a photo the list already has (library suggestion, undo); null [text] = the photo's label. */
    @Serializable
    @SerialName("reuse")
    data class AddWithPhoto(
        val clientId: Long,
        val photo: PhotoRef,
        val text: String?,
        val author: String,
        val done: Boolean = false,
    ) : PendingOp

    @Serializable
    @SerialName("done")
    data class SetDone(val itemId: Long, val done: Boolean) : PendingOp

    /** Text and/or remember flag of a photo item; null = leave as is. */
    @Serializable
    @SerialName("edit")
    data class Edit(val itemId: Long, val text: String?, val persist: Boolean? = null) : PendingOp

    @Serializable
    @SerialName("delete")
    data class Delete(val itemId: Long) : PendingOp

    @Serializable
    @SerialName("clear")
    data object ClearDone : PendingOp

    /** Right after the open item [after]; null = to the top. */
    @Serializable
    @SerialName("move")
    data class Move(val itemId: Long, val after: Long?) : PendingOp

    @Serializable
    @SerialName("rename")
    data class Rename(val name: String) : PendingOp

    /** New label of a remembered photo; every item with the photo takes it. */
    @Serializable
    @SerialName("relabel")
    data class Relabel(val photoId: Long, val label: String) : PendingOp

    /** Removes a photo from the library; items keep it. */
    @Serializable
    @SerialName("forget")
    data class Forget(val photoId: Long) : PendingOp
}

/** Pure queue logic: merging operations and showing them on top of the saved list. */
object PendingOps {
    fun isTemp(id: Long): Boolean = id < 0

    private val separators = Regex("[,;\\n]")

    /** Same splitting as the server: commas, semicolons and newlines. */
    fun split(text: String): List<String> =
        text.split(separators).map { it.trim() }.filter { it.isNotEmpty() }

    /** Absolute: the last tap wins. A temporary item keeps the flag in its add operation. */
    fun setDone(ops: List<PendingOp>, itemId: Long, done: Boolean): List<PendingOp> =
        if (isTemp(itemId)) {
            ops.map { if (it.adds(itemId)) it.withDone(done) else it }
        } else {
            ops.filterNot { it is PendingOp.SetDone && it.itemId == itemId } + PendingOp.SetDone(itemId, done)
        }

    /**
     * [text] and/or [persist] (photo items: remember or forget the photo);
     * null = unchanged. A temporary item takes the change into its add operation.
     */
    fun edit(ops: List<PendingOp>, itemId: Long, text: String?, persist: Boolean? = null): List<PendingOp> {
        if (isTemp(itemId)) {
            return ops.flatMap<PendingOp, PendingOp> { op ->
                when {
                    !op.adds(itemId) -> listOf(op)
                    op is PendingOp.Add -> listOf(op.copy(text = text ?: op.text))
                    op is PendingOp.AddPhoto -> listOf(op.copy(text = text ?: op.text, remember = persist ?: op.remember))
                    op is PendingOp.AddWithPhoto -> listOfNotNull(
                        op.copy(text = text ?: op.text),
                        // shortcut: remembering an unsent reused photo is not supported; forgetting it is.
                        PendingOp.Forget(op.photo.id).takeIf { persist == false },
                    )
                    else -> listOf(op)
                }
            }
        }
        val earlier = ops.filterIsInstance<PendingOp.Edit>().firstOrNull { it.itemId == itemId }
        return ops.filterNot { it === earlier } +
            PendingOp.Edit(itemId, text ?: earlier?.text, persist ?: earlier?.persist)
    }

    /** A temporary item is simply never sent; a remembered photo of it stays in the library. */
    fun delete(ops: List<PendingOp>, itemId: Long): List<PendingOp> =
        if (isTemp(itemId)) {
            ops.mapNotNull { if (it.adds(itemId)) withoutItem(it) else it }
        } else {
            ops.filterNot {
                (it is PendingOp.SetDone && it.itemId == itemId) ||
                    (it is PendingOp.Edit && it.itemId == itemId) ||
                    (it is PendingOp.Move && it.itemId == itemId)
            } + PendingOp.Delete(itemId)
        }

    /** Checked-off items that were never sent are dropped; the server clears the rest. */
    fun clearDone(ops: List<PendingOp>): List<PendingOp> {
        val kept = ops.mapNotNull { if (it.addsDoneItem()) withoutItem(it) else it }
        return if (kept.lastOrNull() == PendingOp.ClearDone) kept else kept + PendingOp.ClearDone
    }

    /** Only the last move of an item counts. */
    fun move(ops: List<PendingOp>, itemId: Long, after: Long?): List<PendingOp> =
        ops.filterNot { it is PendingOp.Move && it.itemId == itemId } + PendingOp.Move(itemId, after)

    fun rename(ops: List<PendingOp>, name: String): List<PendingOp> =
        ops.filterNot { it is PendingOp.Rename } + PendingOp.Rename(name)

    fun relabel(ops: List<PendingOp>, photoId: Long, label: String): List<PendingOp> =
        ops.filterNot { it is PendingOp.Relabel && it.photoId == photoId } + PendingOp.Relabel(photoId, label)

    fun forget(ops: List<PendingOp>, photoId: Long): List<PendingOp> =
        ops.filterNot { it is PendingOp.Relabel && it.photoId == photoId } + PendingOp.Forget(photoId)

    /** The photo [tempId] was uploaded as [photo]: later operations use its server id and name. */
    fun resolvePhoto(ops: List<PendingOp>, tempId: Long, photo: PhotoRef): List<PendingOp> = ops.map { op ->
        when {
            op is PendingOp.AddWithPhoto && op.photo.id == tempId -> op.copy(photo = photo)
            op is PendingOp.Relabel && op.photoId == tempId -> op.copy(photoId = photo.id)
            op is PendingOp.Forget && op.photoId == tempId -> op.copy(photoId = photo.id)
            else -> op
        }
    }

    /** Names of the photos [snapshot] and [ops] show or still need (everything else may go). */
    fun photoNames(snapshot: OfflineSnapshot?, ops: List<PendingOp>): Set<String> = buildSet {
        snapshot?.items?.forEach { item -> item.photo?.let { add(it.name) } }
        snapshot?.photos?.forEach { add(it.name) }
        for (op in ops) {
            when (op) {
                is PendingOp.AddPhoto -> add(op.photo.name)
                is PendingOp.AddWithPhoto -> add(op.photo.name)
                else -> Unit
            }
        }
    }

    /** The saved list with all pending operations applied, in order. */
    fun apply(base: OfflineSnapshot, ops: List<PendingOp>): OfflineSnapshot = ops.fold(base, ::applyOne)

    private fun applyOne(s: OfflineSnapshot, op: PendingOp): OfflineSnapshot = when (op) {
        is PendingOp.Add -> s.copy(items = addLocal(s.items, op))
        is PendingOp.AddPhoto -> s.copy(
            items = if (op.removed) s.items else s.items + newItem(op.clientId, op.text, op.author, op.done, op.photo),
            photos = if (op.remember && op.text.isNotBlank()) listOf(library(op.photo, op.text)) + s.photos else s.photos,
        )
        is PendingOp.AddWithPhoto -> {
            val text = op.text ?: s.photos.firstOrNull { it.id == op.photo.id }?.label.orEmpty()
            s.copy(items = s.items + newItem(op.clientId, text, op.author, op.done, op.photo))
        }
        is PendingOp.SetDone -> s.copy(items = s.items.map { if (it.id == op.itemId) it.copy(done = op.done) else it })
        is PendingOp.Edit -> edited(s, op)
        is PendingOp.Delete -> s.copy(items = s.items.filterNot { it.id == op.itemId })
        PendingOp.ClearDone -> s.copy(items = s.items.filterNot { it.done })
        is PendingOp.Move -> s.copy(items = moved(s.items, op))
        is PendingOp.Rename -> s.copy(name = op.name)
        is PendingOp.Relabel -> s.copy(
            photos = s.photos.map { if (it.id == op.photoId) it.copy(label = op.label) else it },
            items = s.items.map { if (it.photo?.id == op.photoId) it.copy(text = op.label, emoji = null) else it },
        )
        is PendingOp.Forget -> s.copy(photos = s.photos.filterNot { it.id == op.photoId })
    }

    private fun edited(s: OfflineSnapshot, op: PendingOp.Edit): OfflineSnapshot {
        val item = s.items.firstOrNull { it.id == op.itemId } ?: return s
        val text = op.text ?: item.displayText
        val photo = item.photo
        val persist = op.persist
        val photos = when {
            photo == null || persist == null -> s.photos
            !persist -> s.photos.filterNot { it.id == photo.id }
            s.photos.any { it.id == photo.id } -> s.photos
            else -> listOf(library(photo, text)) + s.photos
        }
        val items = if (op.text == null) s.items else s.items.map { if (it.id == op.itemId) it.copy(text = op.text, emoji = null) else it }
        return s.copy(items = items, photos = photos)
    }

    /** Like the server: a missing target leaves the order as it is. */
    private fun moved(items: List<Item>, op: PendingOp.Move): List<Item> {
        val item = items.firstOrNull { it.id == op.itemId } ?: return items
        val rest = items.filterNot { it.id == op.itemId }
        val index = if (op.after == null) 0 else rest.indexOfFirst { it.id == op.after } + 1
        if (op.after != null && index == 0) return items
        return rest.toMutableList().apply { add(index, item) }
    }

    /** Like the server: a duplicate of an open item is skipped, one of a checked-off item comes back. */
    private fun addLocal(items: List<Item>, op: PendingOp.Add): List<Item> {
        val key = op.text.trim().lowercase()
        val existing = items.firstOrNull { it.photo == null && it.text.trim().lowercase() == key }
        if (existing != null) {
            return if (existing.done) items.map { if (it.id == existing.id) it.copy(done = op.done) else it } else items
        }
        return items + newItem(op.clientId, op.text, op.author, op.done, photo = null)
    }

    private fun newItem(id: Long, text: String, author: String, done: Boolean, photo: PhotoRef?) =
        Item(id = id, text = text, author = author.ifBlank { null }, done = done, photo = photo)

    private fun library(photo: PhotoRef, label: String) =
        LibraryPhoto(id = photo.id, name = photo.name, label = label, thumb = photo.thumb)

    private fun PendingOp.adds(itemId: Long): Boolean = when (this) {
        is PendingOp.Add -> clientId == itemId
        is PendingOp.AddPhoto -> clientId == itemId && !removed
        is PendingOp.AddWithPhoto -> clientId == itemId
        else -> false
    }

    private fun PendingOp.addsDoneItem(): Boolean = when (this) {
        is PendingOp.Add -> done
        is PendingOp.AddPhoto -> done && !removed
        is PendingOp.AddWithPhoto -> done
        else -> false
    }

    private fun PendingOp.withDone(done: Boolean): PendingOp = when (this) {
        is PendingOp.Add -> copy(done = done)
        is PendingOp.AddPhoto -> copy(done = done)
        is PendingOp.AddWithPhoto -> copy(done = done)
        else -> this
    }

    /** An unsent item goes away: its add is dropped, except a remembered photo that stays in the library. */
    private fun withoutItem(op: PendingOp): PendingOp? =
        if (op is PendingOp.AddPhoto && op.remember) op.copy(removed = true) else null
}
