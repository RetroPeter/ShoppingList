package com.retropeter.shoppinglist

/**
 * Moves lists kept only on this phone to a server: each list is created
 * there and its items and photos are queued like changes made offline,
 * then sent. Whatever cannot be sent now stays queued and follows as soon
 * as the list is opened.
 */
internal class LocalUpload(private val host: FlowHost, private val store: OfflineStore) {

    /**
     * Uploads [lists] in order to [server]; [moved] runs for each list once
     * it lives on the server. Throws at the first failure: lists moved so
     * far stay moved, the rest stays local.
     */
    suspend fun upload(lists: List<FollowedList>, server: String, moved: (old: FollowedList, new: FollowedList) -> Unit) {
        for (list in lists) {
            val snapshot = store.load(list.identity)?.snapshot ?: OfflineSnapshot(list.name, emptyList())
            val created = host.withClient(server, null) { it.createList(list.name) }
            val target = FollowedList(ListIdentity(server, ShareLinks.normalizeCode(created.code) ?: created.code), created.name)
            var next = -1L
            val ops = LocalLists.recreate(snapshot) { next-- }
            store.move(list.identity, target.identity)
            store.save(target.identity, OfflineList(OfflineSnapshot(created.name, emptyList()), ops, next))
            moved(list, target)
            val queue = OfflineQueue(store).apply { load(target.identity) }
            host.withClient(server, target.identity.code) { client ->
                queue.flush(client, isCurrent = { true }, onSent = {}, report = {})
            }
        }
    }
}
