package com.nineeightsixfour.app

import com.nineeightsixfour.app.adblock.AdBlocker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockerTest {

    @Test
    fun blocksKnownAdHostsAndSubdomains() {
        assertTrue(AdBlocker.isBlockedHost("doubleclick.net"))
        assertTrue(AdBlocker.isBlockedHost("ads.sub.doubleclick.net"))
        assertTrue(AdBlocker.isBlockedHost("popads.net"))
        assertTrue(AdBlocker.isBlockedHost("cdn.adsterra.com."))
        assertFalse(AdBlocker.isBlockedHost("example.com"))
    }

    @Test
    fun blocksIntentAndAdNavigations() {
        assertTrue(AdBlocker.shouldBlockNavigation("intent://scan/#Intent;scheme=zxing;end"))
        assertTrue(AdBlocker.shouldBlockNavigation("market://details?id=com.example.spam"))
        assertTrue(AdBlocker.shouldBlockNavigation("https://track.popcash.net/click"))
        assertFalse(AdBlocker.shouldBlockNavigation("https://video-site.example.com/watch/42"))
    }

    @Test
    fun baseDomainHandlesStandardAndTwoPartTlds() {
        assertEquals("example.com", AdBlocker.baseDomain("cdn.video.example.com"))
        assertEquals("bbc.co.uk", AdBlocker.baseDomain("www.bbc.co.uk"))
        assertEquals("site.com.ng", AdBlocker.baseDomain("m.site.com.ng"))
    }

    @Test
    fun crossDomainRedirectBlocksPopupsButAllowsSameDomainAndSearchEngines() {
        // Streaming site -> popup ad domain: BLOCKED
        assertTrue(
            AdBlocker.isCrossDomainRedirect(
                "https://stream-site.example.com/watch/1",
                "https://random-casino.xyz/landing"
            )
        )
        // Same base domain (subdomain change): ALLOWED
        assertFalse(
            AdBlocker.isCrossDomainRedirect(
                "https://stream-site.example.com/watch/1",
                "https://player.stream-site.example.com/embed/1"
            )
        )
        // Google search result click -> external site: ALLOWED
        assertFalse(
            AdBlocker.isCrossDomainRedirect(
                "https://www.google.com/search?q=videos",
                "https://vimeo.com/123456"
            )
        )
        // Bing search result click -> external site: ALLOWED
        assertFalse(
            AdBlocker.isCrossDomainRedirect(
                "https://www.bing.com/search?q=clips",
                "https://archive.org/details/sample"
            )
        )
    }
}
