package com.metrolist.innertube.pages

import com.metrolist.innertube.models.response.SearchResponse
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchResponseParseTest {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    @Test
    fun responseContextWithoutServiceTrackingParamsParses() {
        val payload =
            """
            {
              "contents": null,
              "continuationContents": null,
              "responseContext": { "visitorData": "guest-123" }
            }
            """.trimIndent()
        val parsed = json.decodeFromString<SearchResponse>(payload)
        assertEquals("guest-123", parsed.responseContext?.visitorData)
        assertNull(parsed.responseContext?.serviceTrackingParams)
    }

    @Test
    fun responseContextWithoutVisitorDataParses() {
        val payload =
            """
            {
              "contents": null,
              "continuationContents": null,
              "responseContext": {}
            }
            """.trimIndent()
        val parsed = json.decodeFromString<SearchResponse>(payload)
        assertNull(parsed.responseContext?.visitorData)
    }
}
