package com.retropeter.shoppinglist

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import kotlinx.serialization.json.Json

class SettingsStore(
    context: Context,
    private val crypter: Crypter = KeystoreCrypter("shoppinglist_codes_v1"),
) : AppSettings {
    private val prefs = context.getSharedPreferences("shoppinglist", Context.MODE_PRIVATE)

    override var swipeGestures: Boolean
        get() = prefs.getBoolean("swipe_gestures", true)
        set(value) = prefs.edit { putBoolean("swipe_gestures", value) }

    override var defaultApiUrl: String
        get() = prefs.getString("api_url", null).orEmpty()
        set(value) = prefs.edit { putString("api_url", value) }

    override var userName: String
        get() = prefs.getString("user_name", "").orEmpty()
        set(value) = prefs.edit { putString("user_name", value) }

    override var followedLists: FollowedLists
        get() {
            // The list codes are secrets: stored encrypted (Android Keystore). Older
            // versions kept them as plain text; those are read once and re-saved encrypted.
            val encrypted = prefs.getString("followed_lists_enc", null)
            val legacy = prefs.getString("followed_lists", null)
            val saved = encrypted?.let { decryptLists(it) } ?: legacy
            val lists = FollowedLists.decode(saved, defaultApiUrl,
                prefs.getString("list_code", null), prefs.getString("list_name", "").orEmpty())
            if (encrypted == null) followedLists = lists
            return lists
        }
        set(value) {
            val sealed = runCatching {
                Base64.encodeToString(crypter.encrypt(json.encodeToString(value).toByteArray()), Base64.NO_WRAP)
            }.getOrNull()
            // Never fall back to plain text: if encryption fails, nothing is stored.
            prefs.edit {
                if (sealed != null) putString("followed_lists_enc", sealed)
                remove("followed_lists")
                remove("list_code")
                remove("list_name")
            }
        }

    private fun decryptLists(sealed: String): String? = runCatching {
        String(crypter.decrypt(Base64.decode(sealed, Base64.NO_WRAP)))
    }.getOrNull()

    override val apiUrl: String get() = followedLists.activeList?.identity?.apiUrl ?: defaultApiUrl
    override val listCode: String? get() = followedLists.activeList?.identity?.code
    override var listName: String
        get() = followedLists.activeList?.name.orEmpty()
        set(value) {
            val lists = followedLists
            val identity = lists.active ?: return
            followedLists = lists.rename(identity, value)
        }

    override fun setList(url: String, code: String, name: String) {
        followedLists = followedLists.upsert(FollowedList(ListIdentity(url, code), name))
        if (defaultApiUrl.isBlank()) defaultApiUrl = url
    }

    override fun clearList() {
        val lists = followedLists
        val identity = lists.active ?: return
        followedLists = lists.remove(identity)
    }

    /** Emojis picked last in the emoji picker, newest first. */
    override val recentEmojis: List<String>
        get() = prefs.getString("recent_emojis", "").orEmpty().split(' ').filter { it.isNotEmpty() }

    override fun addRecentEmoji(emoji: String) = prefs.edit {
        val recent = (listOf(emoji) + recentEmojis.filter { it != emoji }).take(MAX_RECENT_EMOJIS)
        putString("recent_emojis", recent.joinToString(" "))
    }

    /** Word list of [url] for autocompletion; only the current server's list is kept. */
    override fun cachedWords(url: String): WordList? =
        prefs.getString("words", null)
            ?.let { runCatching { json.decodeFromString<WordList>(it) }.getOrNull() }
            ?.takeIf { it.url == url }

    override fun cacheWords(url: String, words: WordList) = prefs.edit {
        putString("words", json.encodeToString(words.copy(url = url)))
    }

    /** Fingerprint of the certificate the user trusted for `host:port` (self-signed servers). */
    override fun pinnedCert(endpoint: String): String? = prefs.getString(CERT_PREFIX + endpoint, null)

    override fun pinCert(endpoint: String, fingerprint: String) = prefs.edit {
        putString(CERT_PREFIX + endpoint, fingerprint)
    }

    /** Hash of the privacy notice last shown for [url] (stored per API URL). */
    override fun acceptedPrivacyHash(url: String): String? = prefs.getString(PRIVACY_PREFIX + url, null)

    override fun setAcceptedPrivacyHash(url: String, hash: String) = prefs.edit {
        putString(PRIVACY_PREFIX + url, hash)
    }

    private companion object {
        const val PRIVACY_PREFIX = "privacy_hash:"
        const val CERT_PREFIX = "cert:"
        const val MAX_RECENT_EMOJIS = 32
        val json = Json { ignoreUnknownKeys = true }
    }
}
