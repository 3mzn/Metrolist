package com.metrolist.innertube.pages

import com.metrolist.innertube.YouTube
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRoutingTest {
    private val catalogCont = SearchContinuation("tok-catalog", authenticated = false, visitorData = "guest-visitor")
    private val authCont = SearchContinuation("tok-auth", authenticated = true, visitorData = null)

    private fun route(
        filter: YouTube.SearchFilter?,
        cookieBlank: Boolean,
        record: Boolean,
    ) = decideSearchRoute(filter, cookieBlank, null, record)

    // --- Account-direct branch (non-SONG filter) ---

    @Test
    fun `non-song filter signed in record true is account-direct with login`() {
        val r = route(YouTube.SearchFilter.FILTER_VIDEO, cookieBlank = false, record = true)
        assertEquals(SearchRoute.ACCOUNT_DIRECT, r.route)
        assertTrue(r.setLogin)
        assertFalse(r.fireHistoryWrite)
    }

    @Test
    fun `non-song filter signed out is account-direct with login flag but no cookie`() {
        // Upstream branch 1 always passes setLogin = record; with a blank cookie the
        // request carries no account auth on the wire.
        val r = route(YouTube.SearchFilter.FILTER_ARTIST, cookieBlank = true, record = true)
        assertEquals(SearchRoute.ACCOUNT_DIRECT, r.route)
        assertTrue(r.setLogin)
        assertFalse(r.fireHistoryWrite)
    }

    @Test
    fun `non-song filter record false is account-direct without login`() {
        val r = route(YouTube.SearchFilter.FILTER_ALBUM, cookieBlank = false, record = false)
        assertEquals(SearchRoute.ACCOUNT_DIRECT, r.route)
        assertFalse(r.setLogin)
        assertFalse(r.fireHistoryWrite)
    }

    // --- Account-direct branch (authenticated continuation) ---

    @Test
    fun `authenticated continuation forces account-direct even for song and catalog-shaped input`() {
        val r = decideSearchRoute(YouTube.SearchFilter.FILTER_SONG, cookieBlank = false, authCont, true)
        assertEquals(SearchRoute.ACCOUNT_DIRECT, r.route)
        assertTrue(r.setLogin)
        assertFalse(r.fireHistoryWrite)
    }

    @Test
    fun `authenticated continuation with record false is account-direct without login`() {
        val r = decideSearchRoute(null, cookieBlank = false, authCont, false)
        assertEquals(SearchRoute.ACCOUNT_DIRECT, r.route)
        assertFalse(r.setLogin)
        assertFalse(r.fireHistoryWrite)
    }

    // --- Signed-out first page ---

    @Test
    fun `signed out all-filter first page is main-anonymous`() {
        val r = route(null, cookieBlank = true, record = true)
        assertEquals(SearchRoute.MAIN_ANONYMOUS, r.route)
        assertFalse(r.setLogin)
        assertFalse(r.fireHistoryWrite)
    }

    @Test
    fun `signed out song first page is main-anonymous`() {
        val r = route(YouTube.SearchFilter.FILTER_SONG, cookieBlank = true, record = false)
        assertEquals(SearchRoute.MAIN_ANONYMOUS, r.route)
        assertFalse(r.setLogin)
        assertFalse(r.fireHistoryWrite)
    }

    // --- Signed-out catalog continuation stays catalog ---

    @Test
    fun `signed out catalog continuation is catalog`() {
        val r = decideSearchRoute(null, cookieBlank = true, catalogCont, true)
        assertEquals(SearchRoute.CATALOG, r.route)
        assertFalse(r.setLogin)
        assertFalse(r.fireHistoryWrite)
    }

    // --- Catalog branch (signed in, All / SONG) ---

    @Test
    fun `signed in all-filter record true is catalog with history write`() {
        val r = route(null, cookieBlank = false, record = true)
        assertEquals(SearchRoute.CATALOG, r.route)
        assertFalse(r.setLogin)
        assertTrue(r.fireHistoryWrite)
    }

    @Test
    fun `signed in all-filter record false is catalog without history write`() {
        val r = route(null, cookieBlank = false, record = false)
        assertEquals(SearchRoute.CATALOG, r.route)
        assertFalse(r.setLogin)
        assertFalse(r.fireHistoryWrite)
    }

    @Test
    fun `signed in song record true is catalog with history write`() {
        val r = route(YouTube.SearchFilter.FILTER_SONG, cookieBlank = false, record = true)
        assertEquals(SearchRoute.CATALOG, r.route)
        assertFalse(r.setLogin)
        assertTrue(r.fireHistoryWrite)
    }

    @Test
    fun `signed in song catalog continuation is catalog without history write`() {
        val r = decideSearchRoute(YouTube.SearchFilter.FILTER_SONG, cookieBlank = false, catalogCont, true)
        assertEquals(SearchRoute.CATALOG, r.route)
        assertFalse(r.setLogin)
        assertFalse(r.fireHistoryWrite)
    }

    // --- Derivation ---

    @Test
    fun `catalog derivation uses response visitor`() {
        val c = deriveSearchContinuation("tok2", authenticated = false, responseVisitorData = "v2", previous = catalogCont)
        assertEquals(SearchContinuation("tok2", false, "v2"), c)
    }

    @Test
    fun `catalog derivation falls back to previous visitor when response visitor blank`() {
        val blank = deriveSearchContinuation("tok2", false, "  ", catalogCont)
        assertEquals("guest-visitor", blank.visitorData)
        val missing = deriveSearchContinuation("tok2", false, null, catalogCont)
        assertEquals("guest-visitor", missing.visitorData)
    }

    @Test
    fun `catalog derivation has null visitor when none anywhere`() {
        val c = deriveSearchContinuation("tok2", false, null, null)
        assertFalse(c.authenticated)
        assertNull(c.visitorData)
    }

    @Test
    fun `authenticated derivation drops visitor`() {
        val c = deriveSearchContinuation("tok2", true, "v2", catalogCont)
        assertTrue(c.authenticated)
        assertNull(c.visitorData)
    }

    // --- Filter equality ---

    @Test
    fun `filter song equality is by value`() {
        assertEquals(YouTube.SearchFilter.FILTER_SONG, YouTube.SearchFilter(YouTube.SearchFilter.FILTER_SONG.value))
        assertFalse(YouTube.SearchFilter.FILTER_SONG == YouTube.SearchFilter.FILTER_VIDEO)
    }
}
