package com.retropeter.shoppinglist

/** Finds the API URL behind what the user typed or a share link names. */
internal class ServerResolver(private val host: FlowHost, private val store: AppSettings) {

    suspend fun resolve(input: String): String =
        probe(ShareLinks.serverCandidates(input) ?: throw IllegalArgumentException("Invalid server"))

    /** The current server or the only candidate: used without a probe. */
    fun known(candidates: List<String>): String? =
        candidates.firstOrNull { it == store.apiUrl } ?: candidates.singleOrNull()

    /**
     * The server among [candidates] (see [ShareLinks.serverCandidates]):
     * [known], else the first that answers GET /info - `https://` before
     * `http://`. Throws the first failure; an untrusted certificate at once,
     * as it is never a reason to fall back to http.
     */
    suspend fun probe(candidates: List<String>): String {
        known(candidates)?.let { return it }
        var failure: Exception? = null
        for (candidate in candidates) {
            tryOrElse({
                host.withClient(candidate, null) { it.info() }
                return candidate
            }) { e ->
                if (e.toAppError() is AppError.UntrustedCertificate) throw e
                if (failure == null) failure = e
            }
        }
        throw failure ?: IllegalArgumentException("Invalid server")
    }

    /**
     * `GET <base>/info` of a foreign share link: its api_url, else the base
     * itself - also when /info is missing (404), unreachable or not our
     * JSON (a share host that is not an API). Other HTTP errors stay errors.
     */
    suspend fun lookupApiUrl(base: String): String {
        val info = tryOrElse({
            host.withClient(base, null) { it.info() }
        }) { e ->
            when (val error = e.toAppError()) {
                is AppError.Unreachable, AppError.InvalidResponse, AppError.ListNotFound -> return base
                is AppError.Http -> if (error.status == 404) return base else throw e
                else -> throw e
            }
        }
        return info.apiUrl?.let(ShareLinks::httpUrl) ?: base
    }

    /** API URL of [target] + its list (proves the code exists). */
    suspend fun resolve(target: JoinTarget): Pair<String, ListResponse> {
        val url = when (target) {
            is JoinTarget.Direct -> target.apiUrl ?: store.apiUrl
            is JoinTarget.Lookup -> lookupApiUrl(target.base)
        }
        val list = host.withClient(url, target.code) { it.list() }
        return url to list
    }
}
