package com.metrolist.innertube.pages

import com.metrolist.innertube.YouTube

/** Which request path a search takes. See UPSTREAM_PORT_PLAN.md catalog-search section. */
enum class SearchRoute {
    /** Account session, `setLogin = recordSearchHistory`. */
    ACCOUNT_DIRECT,

    /** Main session without account context, `setLogin = false`. */
    MAIN_ANONYMOUS,

    /** Isolated guest session without account context, `setLogin = false`. */
    CATALOG,
}

data class SearchRouting(
    val route: SearchRoute,
    /** Explicit login flag for the request; never null once routed. */
    val setLogin: Boolean,
    /** Whether the authenticating parallel account request also fires. */
    val fireHistoryWrite: Boolean,
)

/**
 * Upstream `requestSearch` branching (Metrolist #6337 + #6553), as a pure function
 * so the matrix can be unit-tested without network or singleton state.
 */
fun decideSearchRoute(
    filter: YouTube.SearchFilter?,
    cookieBlank: Boolean,
    continuation: SearchContinuation?,
    recordSearchHistory: Boolean,
): SearchRouting {
    val useAccount = recordSearchHistory && !cookieBlank
    val fireHistoryWrite =
        useAccount &&
            continuation == null &&
            (filter == null || filter == YouTube.SearchFilter.FILTER_SONG)

    return when {
        (filter != null && filter != YouTube.SearchFilter.FILTER_SONG) ||
            continuation?.authenticated == true ->
            SearchRouting(SearchRoute.ACCOUNT_DIRECT, recordSearchHistory, fireHistoryWrite)

        cookieBlank && continuation == null ->
            SearchRouting(SearchRoute.MAIN_ANONYMOUS, false, fireHistoryWrite)

        else -> SearchRouting(SearchRoute.CATALOG, false, fireHistoryWrite)
    }
}

/**
 * Derives the next page's continuation from a routed response.
 * Catalog pages carry the response visitor (falling back to [previous]'s);
 * authenticated pages carry no visitor.
 */
fun deriveSearchContinuation(
    token: String,
    authenticated: Boolean,
    responseVisitorData: String?,
    previous: SearchContinuation?,
): SearchContinuation =
    SearchContinuation(
        token = token,
        authenticated = authenticated,
        visitorData =
            if (authenticated) {
                null
            } else {
                responseVisitorData?.takeIf { it.isNotBlank() } ?: previous?.visitorData
            },
    )
