package com.retropeter.shoppinglist

enum class Action { ADD, EDIT, REMOVE, CHECK, CLEAR, PHOTO, RENAME, RESTORE, RELABEL, FORGET, MOVE, DELETE_LIST }

/** One-shot feedback for the snackbar. */
sealed interface UiMessage {
    data class Skipped(val count: Int) : UiMessage
    data class Removed(val item: Item) : UiMessage
    data class Transferred(val itemId: Long, val target: FollowedList, val operation: String) : UiMessage
    data class Cleared(val count: Int) : UiMessage
    data class Failed(val action: Action, val error: AppError) : UiMessage

    /** A photo was not remembered: the list is at its limit of remembered photos. */
    data object PhotoLimit : UiMessage

    /** A deep link without a usable code. */
    data object InvalidLink : UiMessage
    data object ListGone : UiMessage

    /** Offline changes the server refused (e.g. the item is gone); they were dropped. */
    data class SyncDropped(val count: Int) : UiMessage
}

data class UiEvent(val message: UiMessage, val session: Long? = null)

enum class Screen {
    /** First start (no user name yet). */
    SETTINGS,

    /** No list: create or join one. */
    START,
    LIST,
}

/** Privacy notice of the configured server, shown full-screen. */
data class PrivacyState(
    /** Shown automatically because the notice is new/changed for this server. */
    val required: Boolean,
    val hash: String?,
    val markdown: String? = null,
    val loading: Boolean = true,
    val error: AppError? = null,
    /** The server provides no notice (SHOPPINGLIST_PRIVACY=off). */
    val unavailable: Boolean = false,
)

/** Join confirmation for a deep link. */
data class PendingJoin(
    val code: String,
    /** Resolved API URL; set together with [name]. */
    val apiUrl: String? = null,
    val name: String? = null,
    val error: AppError? = null,
) {
    val loading: Boolean get() = name == null && error == null
}

/** Share dialog: lists of the active server, the selection and its link. */
data class ShareState(
    /** Active list first, then the others in selector order. */
    val candidates: List<FollowedList>,
    /** Selected codes in [candidates] order. */
    val selected: List<String>,
    val link: String? = null,
    val error: AppError? = null,
) {
    val loading: Boolean get() = selected.isNotEmpty() && link == null && error == null
}

/** Join dialog of a bundle link; [lists] = the lists not saved yet. */
data class PendingBundle(
    val apiUrl: String? = null,
    val lists: List<FollowedList>? = null,
    val error: AppError? = null,
) {
    val loading: Boolean get() = lists == null && error == null
}

/** Asks whether to move [lists] (kept only on this phone) to the configured server. */
data class UploadOffer(
    val lists: List<FollowedList>,
    val busy: Boolean = false,
    val error: AppError? = null,
)

data class UiState(
    val screen: Screen,
    val followedLists: List<FollowedList> = emptyList(),
    val session: Long = 0L,
    val defaultApiUrl: String = "",
    val listConnectionBusy: Boolean = false,
    val transferBusy: Boolean = false,
    val transferError: AppError? = null,
    val listConnectionError: AppError? = null,
    val apiUrl: String,
    val userName: String,
    val swipeGestures: Boolean = true,
    /** Normalized code of the open list. */
    val code: String? = null,
    val name: String = "",
    val connecting: Boolean = false,
    val refreshing: Boolean = false,
    /** Connection problem, shown as a persistent banner until it recovers. */
    val error: AppError? = null,
    val items: List<Item> = emptyList(),
    /** Remembered photos of the list, newest first. */
    val photos: List<LibraryPhoto> = emptyList(),
    val revision: Long = 0L,
    /** GET /info of [apiUrl]; null while unknown. */
    val info: ServerInfo? = null,
    /** Create/join on the start screen is running. */
    val startBusy: Boolean = false,
    val startError: AppError? = null,
    /** Settings: a server address without scheme is being probed. */
    val settingsBusy: Boolean = false,
    val settingsError: AppError? = null,
    /** Asks whether to trust a server certificate Android does not trust. */
    val certPrompt: ServerCert? = null,
    /** Autocompletion words of [apiUrl] (cached, refreshed when /info says so). */
    val words: List<Word> = emptyList(),
    /** The list vanished (404): the start screen explains it. */
    val listGone: Boolean = false,
    val pendingJoin: PendingJoin? = null,
    val share: ShareState? = null,
    val pendingBundle: PendingBundle? = null,
    val privacy: PrivacyState? = null,
    /** Changes made on this phone that the server does not have yet. */
    val pendingChanges: Int = 0,
    val uploadOffer: UploadOffer? = null,
) {
    /** The open list (or, without one, the default) lives only on this phone. */
    val isLocal: Boolean get() = apiUrl == LOCAL_SERVER

    /** A server is configured in the settings. */
    val hasServer: Boolean get() = defaultApiUrl.isNotBlank() && defaultApiUrl != LOCAL_SERVER

    /** Share link of the open list: share_url of the server, else the API URL. */
    val shareLink: String?
        get() = code?.let { ShareLinks.buildLink(info?.shareUrl ?: apiUrl, it) }
}

/**
 * The open item in front of [itemId] in [items] (done items are skipped:
 * the list shows them in their own section), null = it is the first.
 */
fun openItemBefore(items: List<Item>, itemId: Long): Long? {
    val open = items.filterNot { it.done }
    return open.getOrNull(open.indexOfFirst { it.id == itemId } - 1)?.id
}
