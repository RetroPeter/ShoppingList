package com.retropeter.shoppinglist

/** [OfflineStore] in memory; photos by list and name. */
internal class MemoryOffline : OfflineStore {
    val saved = mutableMapOf<ListIdentity, OfflineList>()
    val photos = mutableMapOf<ListIdentity, MutableMap<Pair<String, Boolean>, ByteArray>>()
    override fun load(identity: ListIdentity) = saved[identity]
    override fun save(identity: ListIdentity, data: OfflineList) { saved[identity] = data }
    override fun delete(identity: ListIdentity) {
        saved.remove(identity)
        photos.remove(identity)
    }
    override fun photo(identity: ListIdentity, name: String, thumb: Boolean) = photos[identity]?.get(name to thumb)
    override fun savePhoto(identity: ListIdentity, name: String, thumb: Boolean, jpeg: ByteArray) {
        photos.getOrPut(identity) { mutableMapOf() }[name to thumb] = jpeg
    }
    override fun keepPhotos(identity: ListIdentity, names: Set<String>) {
        photos[identity]?.keys?.removeAll { it.first !in names }
    }
    override fun renamePhoto(identity: ListIdentity, from: String, to: String) {
        val list = photos[identity] ?: return
        for (thumb in listOf(true, false)) list.remove(from to thumb)?.let { list[to to thumb] = it }
    }
    override fun move(from: ListIdentity, to: ListIdentity) {
        saved.remove(from)?.let { saved[to] = it }
        photos.remove(from)?.let { photos[to] = it }
    }
}
