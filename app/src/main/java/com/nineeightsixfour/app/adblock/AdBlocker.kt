package com.nineeightsixfour.app.adblock

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

object AdBlocker {

    private val blockedHosts: HashSet<String> = hashSetOf(
        // Major ad & video ad networks
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "imasdk.googleapis.com",
        "pagead2.googlesyndication.com",
        "tpc.googlesyndication.com",
        "amazon-adsystem.com",
        "aax.amazon-adsystem.com",
        "criteo.com",
        "criteo.net",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "casalemedia.com",
        "adnxs.com",
        "adsrvr.org",
        "advertising.com",
        "adform.net",
        "taboola.com",
        "outbrain.com",
        "mgid.com",
        "revcontent.com",
        "sharethrough.com",
        "smartadserver.com",
        "yieldmo.com",
        "triplelift.com",
        "33across.com",
        "indexww.com",
        "bidswitch.net",
        "lijit.com",
        "sovrn.com",
        "spotxchange.com",
        "spotx.tv",
        "springserve.com",
        "teads.tv",
        "moatads.com",
        "doubleverify.com",
        "adsafeprotected.com",
        "innovid.com",
        "serving-sys.com",
        "flashtalking.com",
        "mediavine.com",
        "adthrive.com",
        "ezoic.net",

        // Popunder / redirect / streaming-site ad networks
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "propellerclick.com",
        "monetag.com",
        "alwingulla.com",
        "onclkds.com",
        "onclickalgo.com",
        "onclickmax.com",
        "onclickperformance.com",
        "adsterra.com",
        "highperformanceformat.com",
        "highcpmgate.com",
        "profitablegatecpm.com",
        "effectivegatecpm.com",
        "topcreativeformat.com",
        "exoclick.com",
        "exosrv.com",
        "realsrv.com",
        "syndication.realsrv.com",
        "trafficjunky.net",
        "trafficjunky.com",
        "trafficfactory.biz",
        "trafficstars.com",
        "juicyads.com",
        "hilltopads.net",
        "hilltopads.com",
        "clickadu.com",
        "clksite.com",
        "adcash.com",
        "acscdn.com",
        "adspyglass.com",
        "a-ads.com",
        "bidvertiser.com",
        "chitika.net",
        "infolinks.com",
        "admaven.com",
        "dolohen.com",
        "pushame.com",
        "pushwhy.com",
        "pushengage.com",
        "richpush.co",
        "galaksion.com",
        "evadav.com",
        "zeropark.com",
        "adskeeper.co.uk",
        "adskeeper.com",
        "tsyndicate.com",
        "magsrv.com",
        "a.magsrv.com",
        "pemsrv.com",
        "betterbanners.org",
        "dtscout.com",
        "histats.com",
        "amung.us",

        // Common trackers / beacons
        "google-analytics.com",
        "googletagmanager.com",
        "scorecardresearch.com",
        "quantserve.com",
        "hotjar.com",
        "clarity.ms",
        "mixpanel.com",
        "segment.io",
        "branch.io",
        "appsflyer.com",
        "adjust.com",
        "bugsnag.com",
        "newrelic.com",
        "bam.nr-data.net"
    )

    private val blockedUrlPatterns = listOf(
        "/pagead/",
        "/ads/vast",
        "/vast.xml",
        "/vmap.xml",
        "popunder",
        "popads",
        "prebid",
        "ad_status.js",
        "googlesyndication",
        "doubleclick"
    )

    fun isBlockedHost(host: String?): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        if (h.isEmpty()) return false
        if (h in blockedHosts) return true
        var dot = h.indexOf('.')
        while (dot > 0 && dot < h.length - 1) {
            val parent = h.substring(dot + 1)
            if (parent in blockedHosts) return true
            dot = h.indexOf('.', dot + 1)
        }
        return false
    }

    fun shouldBlockRequest(request: WebResourceRequest): Boolean {
        // Never block top-level user navigation here (handled by shouldOverrideUrlLoading)
        if (request.isForMainFrame) return false
        val uri = request.url ?: return false
        if (isBlockedHost(uri.host)) return true

        val lower = uri.toString().lowercase()
        return blockedUrlPatterns.any { lower.contains(it) }
    }

    fun shouldBlockNavigation(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        if (lower.startsWith("intent://") || lower.startsWith("market://")) return true
        val host = runCatching { Uri.parse(url).host }.getOrNull()
        return isBlockedHost(host)
    }

    fun emptyResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            200,
            "OK",
            mapOf("Access-Control-Allow-Origin" to "*"),
            ByteArrayInputStream(ByteArray(0))
        )
    }

    /**
     * Lightweight popup defuser (similar to 1DM's window.open-defuser.js)
     * that blocks spam popunders when clicking Play on embedded video sites.
     */
    const val POPUP_DEFUSER_JS: String = """
        (function() {
          if (window.__9864PopupDefuser) return;
          window.__9864PopupDefuser = true;
          var origOpen = window.open;
          window.open = function(url) {
            try {
              if (!url || /^about:blank/i.test(String(url))) return null;
              var targetHost = new URL(String(url), location.href).hostname;
              if (targetHost && targetHost !== location.hostname) {
                return null;
              }
            } catch (e) {
              return null;
            }
            return origOpen.apply(this, arguments);
          };
        })();
    """
}
