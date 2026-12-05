package com.retropeter.shoppinglist

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Server address of lists kept only on this phone: never sent anywhere. */
const val LOCAL_SERVER = "local:"

@Serializable
data class ListIdentity(val apiUrl: String, val code: String) {
    val isLocal: Boolean get() = apiUrl == LOCAL_SERVER
}

@Serializable
data class FollowedList(val identity: ListIdentity, val name: String)

/** Saved memberships and selection are written together as one preference. */
@Serializable
data class FollowedLists(
    val lists: List<FollowedList> = emptyList(),
    val active: ListIdentity? = null,
) {
    val activeList: FollowedList? get() = lists.firstOrNull { it.identity == active }

    fun upsert(list: FollowedList): FollowedLists {
        val existing = lists.any { it.identity == list.identity }
        return copy(
            lists = if (existing) lists.map { if (it.identity == list.identity) list else it } else lists + list,
            active = list.identity,
        )
    }

    /** Adds or updates [added] without changing the active list. */
    fun addAll(added: List<FollowedList>): FollowedLists =
        added.fold(this) { acc, list -> acc.upsert(list) }.copy(active = active)

    fun select(identity: ListIdentity): FollowedLists =
        if (lists.any { it.identity == identity }) copy(active = identity) else this

    fun remove(identity: ListIdentity): FollowedLists {
        val remaining = lists.filterNot { it.identity == identity }
        return copy(lists = remaining, active = active?.takeIf { id -> remaining.any { it.identity == id } }
            ?: remaining.firstOrNull()?.identity)
    }

    /** [old] became [list] (a local list moved to a server); the selection follows it. */
    fun replace(old: ListIdentity, list: FollowedList): FollowedLists = copy(
        lists = lists.map { if (it.identity == old) list else it },
        active = if (active == old) list.identity else active,
    )

    fun rename(identity: ListIdentity, name: String): FollowedLists =
        copy(lists = lists.map { if (it.identity == identity) it.copy(name = name) else it })

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromLegacy(apiUrl: String, code: String?, name: String): FollowedLists {
            val url = ShareLinks.httpUrl(apiUrl) ?: return FollowedLists()
            val normalized = code?.let(ShareLinks::normalizeCode) ?: return FollowedLists()
            return FollowedLists().upsert(FollowedList(ListIdentity(url, normalized), name))
        }

        fun decode(saved: String?, apiUrl: String, code: String?, name: String): FollowedLists {
            val decoded = saved?.let { runCatching { json.decodeFromString<FollowedLists>(it) }.getOrNull() }
                ?: return fromLegacy(apiUrl, code, name)
            val lists = decoded.lists.mapNotNull { list ->
                if (list.identity.isLocal) return@mapNotNull list.takeIf { it.identity.code.isNotBlank() }
                val url = ShareLinks.httpUrl(list.identity.apiUrl) ?: return@mapNotNull null
                val norm = ShareLinks.normalizeCode(list.identity.code) ?: return@mapNotNull null
                list.copy(identity = ListIdentity(url, norm))
            }.distinctBy { it.identity }
            return FollowedLists(lists, decoded.active?.takeIf { id -> lists.any { it.identity == id } }
                ?: lists.firstOrNull()?.identity)
        }
    }
}
