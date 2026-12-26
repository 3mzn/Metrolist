/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.lyrics

/**
 * Provider registry and defaults, following upstream Metrolist (14.2.x):
 * the default order is upstream's (`userConfigurable`), with this fork's
 * extra sources (NetEase, QQ Music, Bini, Genius, Embedded - kept as
 * fallbacks) placed after Paxsenix and before the YouTube entries.
 * Lyprio/lrc.red/Limusic/SimpMusic join the map when their providers land.
 *
 * LyricsPlus is retired (upstream dropped it in the v14 rewrite): the name
 * is recognised only as a dead token inside stored orders, so an old saved
 * order containing it still parses and upgrades.
 */
object LyricsProviderRegistry {
    private val providerMap = mapOf(
        "BetterLyrics" to BetterLyricsProvider,
        "Paxsenix" to PaxsenixLyricsProvider,
        "LrcLib" to LrcLibLyricsProvider,
        "KuGou" to KuGouLyricsProvider,
        "NetEase" to NetEaseLyricsProvider,
        "QQ Music" to QQLyricsProvider,
        "Bini" to BiniLyricsProvider,
        "Unison" to UnisonLyricsProvider,
        "Genius" to GeniusLyricsProvider,
        "Embedded" to EmbeddedLyricsProvider,
        "YouTubeSubtitle" to YouTubeSubtitleLyricsProvider,
        "YouTube" to YouTubeLyricsProvider,
        "Lyprio" to LyprioLyricsProvider,
        "LrcRed" to LrcredLyricsProvider,
        "Limusic" to LimusicLyricsProvider,
        "SimpMusic" to SimpMusicLyricsProvider,
    )

    val providerNames = providerMap.keys.toList()

    /** Removed providers, as named in stored settings and saved lyrics. */
    private val retiredProviderNames = listOf("LYRICSPLUS", "ZEMER")

    fun retiredProviderName(token: String): String? =
        retiredProviderNames.find { it.equals(token.trim(), ignoreCase = true) }

    fun getProviderByName(name: String): LyricsProvider? = providerMap[name]

    fun getProviderName(provider: LyricsProvider): String? =
        providerMap.entries.find { it.value == provider }?.key

    /**
     * Saved orders that are exactly an old default (13.6.3's, or this fork's
     * Wave-2 default) upgrade to the current default instead of pinning the
     * user to a stale ranking forever - upstream's `isLegacyDefaultUserOrder`.
     */
    private val legacyDefaultOrders =
        listOf(
            listOf("BETTERLYRICS", "LRCLIB", "KUGOU", "PAXSENIX", "LYRICSPLUS", "YOUTUBESUBTITLE", "YOUTUBE"),
            listOf(
                "BETTERLYRICS", "LRCLIB", "KUGOU", "PAXSENIX", "NETEASE", "QQ MUSIC", "BINI", "UNISON",
                "GENIUS", "EMBEDDED", "YOUTUBESUBTITLE", "YOUTUBE",
            ),
            // The interim order shipped during this port (before the last four providers landed).
            listOf(
                "LRCLIB", "BETTERLYRICS", "UNISON", "KUGOU", "PAXSENIX", "NETEASE", "QQ MUSIC", "BINI",
                "GENIUS", "EMBEDDED", "YOUTUBESUBTITLE", "YOUTUBE",
            ),
        )

    fun deserializeProviderOrder(orderString: String): List<String> {
        val parsedTokens = orderString.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (parsedTokens.isEmpty()) {
            return getDefaultProviderOrder()
        }
        // Legacy-default detection happens on normalised tokens (retired names
        // kept as markers), then retired tokens drop out of the live order.
        val normalised =
            parsedTokens.mapNotNull { token ->
                retiredProviderName(token) ?: parseProviderToken(token)?.uppercase()
            }
        if (normalised in legacyDefaultOrders) {
            return getDefaultProviderOrder()
        }
        val stored =
            parsedTokens
                .mapNotNull { token -> if (retiredProviderName(token) != null) null else parseProviderToken(token) }
                .distinct()
        // Providers added after the user saved their order join at the end (in default
        // relative order) instead of staying hidden until the order is reset.
        val missing = getDefaultProviderOrder().filter { it !in stored }
        return stored + missing
    }

    /** Maps a stored token (registry key or display name) back to its registry key. */
    private fun parseProviderToken(token: String): String? {
        val trimmed = token.trim()
        providerNames.find { it.equals(trimmed, ignoreCase = true) }?.let { return it }
        return providerMap.entries.firstOrNull { (_, provider) -> provider.name.equals(trimmed, ignoreCase = true) }?.key
    }

    fun serializeProviderOrder(providers: List<String>): String {
        return providers.filter { it in providerNames }.joinToString(",")
    }

    fun getDefaultProviderOrder(): List<String> = listOf(
        // Upstream 14.2.x order, with this fork's extra sources kept after
        // Limusic and before the YouTube entries.
        "Lyprio",
        "LrcRed",
        "LrcLib",
        "BetterLyrics",
        "Unison",
        "KuGou",
        "Paxsenix",
        "Limusic",
        "NetEase",
        "QQ Music",
        "Bini",
        "Genius",
        "Embedded",
        "YouTubeSubtitle",
        "YouTube",
        "SimpMusic",
    )

    fun getOrderedProviders(orderString: String): List<LyricsProvider> {
        val order = deserializeProviderOrder(orderString)
        return order.mapNotNull { getProviderByName(it) }
    }
}
