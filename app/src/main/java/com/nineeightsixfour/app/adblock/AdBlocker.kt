package com.nineeightsixfour.app.adblock

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.net.URI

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
        "/pop?",
        "/popunder",
        "popunder",
        "popads",
        "zoneid=",
        "bannerid=",
        "aff_id=",
        "adurl=",
        "click.php",
        "go.php",
        "out.php",
        "pop.js",
        "adserver",
        "prebid",
        "ad_status.js",
        "googlesyndication",
        "doubleclick"
    )

    private val twoPartTlds = setOf(
        "co.uk", "org.uk", "gov.uk", "ac.uk",
        "com.au", "net.au", "org.au",
        "com.ng", "org.ng", "gov.ng",
        "co.nz", "co.za", "co.jp", "co.in",
        "com.br", "com.mx", "com.tr", "com.sg"
    )

    private val searchEngineLabels = listOf(
        "google.", "bing.", "duckduckgo.", "yahoo.", "yandex."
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

    fun baseDomain(host: String?): String {
        val h = host?.lowercase()?.trimEnd('.') ?: return ""
        if (h.isEmpty()) return ""
        val parts = h.split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return h
        val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
        return if (lastTwo in twoPartTlds && parts.size >= 3) {
            "${parts[parts.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    private fun extractHostJvm(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching { URI(url).host }.getOrNull()
    }

    /**
     * Returns true when a top-level navigation jumps from a non-search http(s) page
     * to a different registrable base domain (classic popunder / ad redirect hijack).
     */
    fun isCrossDomainRedirect(currentPageUrl: String, targetUrl: String?): Boolean {
        if (targetUrl.isNullOrBlank()) return false
        val curLower = currentPageUrl.lowercase()
        val tgtLower = targetUrl.lowercase()
        if (!curLower.startsWith("http://") && !curLower.startsWith("https://")) return false
        if (!tgtLower.startsWith("http://") && !tgtLower.startsWith("https://")) return false

        val curHost = extractHostJvm(currentPageUrl)?.lowercase() ?: return false
        val tgtHost = extractHostJvm(targetUrl)?.lowercase() ?: return false

        // Allow clicking results from search engines
        if (searchEngineLabels.any { curHost.contains(it) }) return false

        val curBase = baseDomain(curHost)
        val tgtBase = baseDomain(tgtHost)
        if (curBase.isEmpty() || tgtBase.isEmpty()) return false
        return curBase != tgtBase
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
        val host = extractHostJvm(url) ?: runCatching { Uri.parse(url).host }.getOrNull()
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
     * Popup & overlay-hijack defuser injected early (onPageStarted + onPageFinished):
     * - Blocks window.open() calls targeting a different hostname or about:blank
     * - Blocks capture-phase clicks on <a target="_blank"> pointing to a different base domain
     *   on non-search pages (stops invisible overlays over video Play buttons)
     */
    const val POPUP_DEFUSER_JS: String = """
        (function() {
          if (window.__9864PopupDefuser) return;
          window.__9864PopupDefuser = true;

          function baseDomain(host) {
            var h = String(host || '').toLowerCase().replace(/\.$/, '');
            var parts = h.split('.').filter(Boolean);
            if (parts.length <= 2) return h;
            var lastTwo = parts[parts.length - 2] + '.' + parts[parts.length - 1];
            var twoPart = { 'co.uk':1, 'org.uk':1, 'gov.uk':1, 'ac.uk':1, 'com.au':1, 'net.au':1, 'org.au':1, 'com.ng':1, 'co.nz':1, 'co.za':1, 'co.jp':1, 'co.in':1, 'com.br':1, 'com.mx':1, 'com.tr':1, 'com.sg':1 };
            return (twoPart[lastTwo] && parts.length >= 3) ? (parts[parts.length - 3] + '.' + lastTwo) : lastTwo;
          }

          function isSearchHost(host) {
            var h = String(host || '').toLowerCase();
            return /(^|\.)(google|bing|duckduckgo|yahoo|yandex)\./.test(h);
          }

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

          document.addEventListener('click', function(e) {
            try {
              if (isSearchHost(location.hostname)) return;
              var el = e.target;
              while (el && el.tagName !== 'A') el = el.parentElement;
              if (!el || !el.href) return;
              if (el.target && String(el.target).toLowerCase() === '_blank') {
                var targetHost = new URL(el.href, location.href).hostname;
                var curBase = baseDomain(location.hostname);
                var tgtBase = baseDomain(targetHost);
                if (curBase && tgtBase && curBase !== tgtBase) {
                  e.preventDefault();
                  e.stopImmediatePropagation();
                }
              }
            } catch (err) {}
          }, true);
        })();
    """
}
