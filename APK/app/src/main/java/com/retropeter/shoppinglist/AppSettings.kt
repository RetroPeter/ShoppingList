package com.retropeter.shoppinglist

/** Persistent app settings; list identity always includes its server. */
interface AppSettings {
    var defaultApiUrl: String
    var userName: String
    /** Swipe left = delete, swipe right = edit; can be switched off. */
    var swipeGestures: Boolean
    var followedLists: FollowedLists
    val apiUrl: String
    val listCode: String?
    var listName: String
    fun setList(url: String, code: String, name: String)
    fun clearList()
    val recentEmojis: List<String>
    fun addRecentEmoji(emoji: String)
    fun cachedWords(url: String): WordList?
    fun cacheWords(url: String, words: WordList)
    fun pinnedCert(endpoint: String): String?
    fun pinCert(endpoint: String, fingerprint: String)
    fun acceptedPrivacyHash(url: String): String?
    fun setAcceptedPrivacyHash(url: String, hash: String)
}
