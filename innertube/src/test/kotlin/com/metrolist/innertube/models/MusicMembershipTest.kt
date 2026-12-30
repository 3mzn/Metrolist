package com.metrolist.innertube.models

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicMembershipTest {
    @Test
    fun accountMenuMembershipFollowsThePagesAndIconsOfItsEntries() {
        val channel = menuEntry("ACCOUNT_BOX", "UCexample", "/channel/UCexample")
        val offer = menuEntry("UNLIMITED", "SPunlimited", "/music_premium")
        val memberships = menuEntry("MONETIZATION_ON", "SPmemberships", "/paid_memberships")
        val offerByUrl =
            """{"compactLinkRenderer": {"navigationEndpoint": {"urlEndpoint": {"url": "https://music.youtube.com/music_premium?x=1"}}}}"""

        assertEquals(MusicMembership.FREE, parseMusicMembership(accountMenu(channel, offer)))
        // Premium Lite or a channel membership.
        assertEquals(MusicMembership.FREE, parseMusicMembership(accountMenu(channel, offer, memberships)))
        assertEquals(MusicMembership.FREE, parseMusicMembership(accountMenu(offerByUrl)))
        assertEquals(MusicMembership.PREMIUM, parseMusicMembership(accountMenu(channel, memberships)))
        // A country without Music Premium.
        assertEquals(MusicMembership.UNKNOWN, parseMusicMembership(accountMenu(channel)))
        // An offer of something other than Music Premium proves neither.
        assertEquals(
            MusicMembership.UNKNOWN,
            parseMusicMembership(accountMenu(menuEntry("UNLIMITED", "SPunlimited", "/premium"), memberships)),
        )
        // A signed-out menu offers Music Premium too.
        assertEquals(MusicMembership.UNKNOWN, parseMusicMembership(accountMenu(offer, signedIn = false)))
        assertEquals(MusicMembership.UNKNOWN, parseMusicMembership("""{"responseContext": {}}"""))
    }

    private fun menuEntry(
        icon: String,
        browseId: String,
        path: String,
    ) = """{"compactLinkRenderer": {
        "icon": {"iconType": "$icon"}, "title": {"runs": [{"text": "Translated"}]},
        "navigationEndpoint": {"browseEndpoint": {"browseId": "$browseId", "canonicalBaseUrl": "$path"}}
    }}"""

    private fun accountMenu(
        vararg entries: String,
        signedIn: Boolean = true,
    ): String {
        val header = """"header": {"activeAccountHeaderRenderer": {"accountName": {"runs": [{"text": "Account"}]}}},"""
        return """{"actions": [{"openPopupAction": {"popup": {"multiPageMenuRenderer": {
            ${if (signedIn) header else ""}
            "sections": [{"multiPageMenuSectionRenderer": {"items": [${entries.joinToString()}]}}]
        }}}}]}"""
    }
}
