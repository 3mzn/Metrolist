/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music.models

import com.metrolist.innertube.models.YTItem
import com.metrolist.innertube.pages.SearchContinuation

/** Search paging state. Artist pages store their raw token in [rawContinuation] instead. */
data class ItemsPage(
    val items: List<YTItem>,
    val continuation: SearchContinuation?,
    val rawContinuation: String? = null,
)
