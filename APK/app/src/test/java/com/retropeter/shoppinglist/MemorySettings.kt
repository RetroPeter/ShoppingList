package com.retropeter.shoppinglist

/** Keeps the real collection operations while replacing only disk persistence. */
internal class MemorySettings : AppSettings {
    override var defaultApiUrl = "https://one.example"
    override var userName = "Alex"
    override var swipeGestures = true
    override var followedLists = FollowedLists()
    override val apiUrl get() = followedLists.activeList?.identity?.apiUrl ?: defaultApiUrl
    override val listCode get() = followedLists.activeList?.identity?.code
    override var listName: String
        get() = followedLists.activeList?.name.orEmpty()
        set(value) { followedLists.active?.let { followedLists = followedLists.rename(it, value) } }
    override fun setList(url: String, code: String, name: String) {
        followedLists = followedLists.upsert(FollowedList(ListIdentity(url, code), name))
    }
    override fun clearList() { followedLists.active?.let { followedLists = followedLists.remove(it) } }
    override val recentEmojis = emptyList<String>()
    override fun addRecentEmoji(emoji: String) = Unit
    private val words = mutableMapOf<String, WordList>()
    override fun cachedWords(url: String) = words[url]
    override fun cacheWords(url: String, words: WordList) { this.words[url] = words }
    private val pins = mutableMapOf<String, String>()
    override fun pinnedCert(endpoint: String) = pins[endpoint]
    override fun pinCert(endpoint: String, fingerprint: String) { pins[endpoint] = fingerprint }
    private val privacy = mutableMapOf<String, String>()
    override fun acceptedPrivacyHash(url: String) = privacy[url]
    override fun setAcceptedPrivacyHash(url: String, hash: String) { privacy[url] = hash }
}
