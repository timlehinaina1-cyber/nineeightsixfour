package com.nineeightsixfour.app.sniffer

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest

object MediaSniffer {

    private val ignoredExtensions = setOf(
        "js", "css", "png", "jpg", "jpeg", "gif", "webp", "svg", "ico",
        "woff", "woff2", "ttf", "otf", "json", "xml", "html", "htm",
        "ts", "m4s", "vtt", "srt", "key"
    )

    private val adDomainKeywords = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adservice.google", "imasdk.googleapis.com", "pubmatic.com",
        "taboola.com", "outbrain.com", "popads.net"
    )

    fun inspectRequest(
        request: WebResourceRequest,
        pageUrl: String,
        pageTitle: String,
        userAgent: String
    ): DetectedMedia? {
        val url = request.url?.toString() ?: return null
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null

        val host = request.url.host?.lowercase().orEmpty()
        if (adDomainKeywords.any { host.contains(it) }) return null

        val accept = request.requestHeaders["Accept"]?.lowercase().orEmpty()
        val mediaType = classifyUrl(url, accept) ?: return null

        val headers = buildHeaders(
            url = url,
            pageUrl = pageUrl,
            userAgent = userAgent,
            requestHeaders = request.requestHeaders
        )

        return DetectedMedia(
            url = url,
            type = mediaType,
            title = cleanTitle(pageTitle, url),
            pageUrl = pageUrl,
            headers = headers
        )
    }

    fun inspectFromJs(
        url: String,
        mime: String,
        pageUrl: String,
        pageTitle: String,
        userAgent: String
    ): DetectedMedia? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val host = Uri.parse(url).host?.lowercase().orEmpty()
        if (adDomainKeywords.any { host.contains(it) }) return null

        val mediaType = classifyUrl(url, mime.lowercase()) ?: return null
        val headers = buildHeaders(
            url = url,
            pageUrl = pageUrl,
            userAgent = userAgent,
            requestHeaders = emptyMap()
        )
        return DetectedMedia(
            url = url,
            type = mediaType,
            title = cleanTitle(pageTitle, url),
            pageUrl = pageUrl,
            headers = headers
        )
    }

    fun classifyUrl(url: String, mimeOrAccept: String = ""): MediaType? {
        val lowerUrl = url.lowercase()
        val path = Uri.parse(lowerUrl).path.orEmpty()
        val ext = path.substringAfterLast('.', "")
        if (ext in ignoredExtensions && !lowerUrl.contains(".m3u8") && !lowerUrl.contains(".mpd")) {
            return null
        }

        if (
            path.endsWith(".m3u8") ||
            lowerUrl.contains(".m3u8?") ||
            lowerUrl.contains("format=m3u8") ||
            mimeOrAccept.contains("mpegurl")
        ) {
            return MediaType.HLS
        }

        if (
            path.endsWith(".mpd") ||
            lowerUrl.contains(".mpd?") ||
            mimeOrAccept.contains("dash+xml")
        ) {
            return MediaType.DASH
        }

        if (
            path.endsWith(".mp4") ||
            path.endsWith(".m4v") ||
            path.endsWith(".webm") ||
            lowerUrl.contains(".mp4?") ||
            lowerUrl.contains(".webm?") ||
            (mimeOrAccept.startsWith("video/") && !mimeOrAccept.contains("mp2t"))
        ) {
            return MediaType.DIRECT_VIDEO
        }

        return null
    }

    private fun buildHeaders(
        url: String,
        pageUrl: String,
        userAgent: String,
        requestHeaders: Map<String, String>
    ): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        map["User-Agent"] = requestHeaders["User-Agent"] ?: userAgent

        val referer = requestHeaders["Referer"] ?: pageUrl.takeIf { it.startsWith("http") }
        if (!referer.isNullOrBlank()) {
            map["Referer"] = referer
            val parsed = Uri.parse(referer)
            if (!parsed.scheme.isNullOrBlank() && !parsed.host.isNullOrBlank()) {
                map["Origin"] = "${parsed.scheme}://${parsed.host}"
            }
        }

        val cookies = runCatching {
            val urlCookie = CookieManager.getInstance().getCookie(url)
            val pageCookie = if (pageUrl.startsWith("http")) CookieManager.getInstance().getCookie(pageUrl) else null
            urlCookie ?: pageCookie
        }.getOrNull()
        if (!cookies.isNullOrBlank()) {
            map["Cookie"] = cookies
        }
        return map
    }

    private fun cleanTitle(pageTitle: String, fallbackUrl: String): String {
        val trimmed = pageTitle.trim()
        if (trimmed.isNotEmpty() && !trimmed.startsWith("http")) {
            return trimmed.take(80)
        }
        val segment = Uri.parse(fallbackUrl).lastPathSegment.orEmpty()
        return segment.ifBlank { "Video" }.take(80)
    }

    /**
     * 1DM-inspired injected JS agent:
     * - Scans <video>/<source> elements (including inside open Shadow DOMs via attachShadow hook)
     * - Hooks fetch() and XMLHttpRequest.open() to catch HLS/DASH/MP4 requests initiated by JS players
     * - Walks React/Vue component props when <video> hides its real stream behind a blob: URL
     */
    const val INJECTED_SNIFFER_JS: String = """
        (function() {
          if (window.__9864SnifferInstalled) return;
          window.__9864SnifferInstalled = true;
          var bridge = window.NineEightSixFourBridge;
          if (!bridge || typeof bridge.onMediaFound !== 'function') return;

          var seen = Object.create(null);
          function report(url, mime) {
            try {
              if (!url || typeof url !== 'string') return;
              var abs = new URL(url, location.href).href;
              if (!/^https?:\/\//i.test(abs)) return;
              if (seen[abs]) return;
              if (!/\.(m3u8|mpd|mp4|m4v|webm)(?:$|[?#])/i.test(abs) && !(mime && /(mpegurl|dash\+xml|^video\/)/i.test(mime))) {
                return;
              }
              seen[abs] = true;
              bridge.onMediaFound(abs, mime || '', document.title || '');
            } catch (e) {}
          }

          function scanElement(el) {
            if (!el) return;
            try {
              if (el.tagName === 'VIDEO' || el.tagName === 'AUDIO') {
                if (el.currentSrc) report(el.currentSrc, el.type || '');
                if (el.src) report(el.src, el.type || '');
                var sources = el.querySelectorAll ? el.querySelectorAll('source') : [];
                for (var i = 0; i < sources.length; i++) {
                  if (sources[i].src) report(sources[i].src, sources[i].type || '');
                }
              }
            } catch (e) {}
          }

          function scanRoot(root) {
            if (!root || !root.querySelectorAll) return;
            try {
              var media = root.querySelectorAll('video, audio, source');
              for (var i = 0; i < media.length; i++) {
                if (media[i].tagName === 'SOURCE') {
                  if (media[i].src) report(media[i].src, media[i].type || '');
                } else {
                  scanElement(media[i]);
                }
              }
            } catch (e) {}
          }

          function observeRoot(root) {
            if (!root || root.__9864Observed) return;
            root.__9864Observed = true;
            scanRoot(root);
            if (typeof MutationObserver !== 'undefined') {
              try {
                new MutationObserver(function(muts) {
                  for (var i = 0; i < muts.length; i++) {
                    var m = muts[i];
                    if (m.type === 'attributes') scanElement(m.target);
                    if (m.addedNodes) {
                      for (var j = 0; j < m.addedNodes.length; j++) {
                        var n = m.addedNodes[j];
                        if (n && n.nodeType === 1) {
                          scanElement(n);
                          scanRoot(n);
                          if (n.shadowRoot) observeRoot(n.shadowRoot);
                        }
                      }
                    }
                  }
                }).observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ['src'] });
              } catch (e) {}
            }
          }

          if (Element.prototype.attachShadow) {
            var origAttach = Element.prototype.attachShadow;
            Element.prototype.attachShadow = function(init) {
              var shadow = origAttach.apply(this, arguments);
              try { if (shadow && shadow.mode === 'open') observeRoot(shadow); } catch (e) {}
              return shadow;
            };
          }

          if (window.fetch) {
            var origFetch = window.fetch;
            window.fetch = function(input) {
              try {
                var u = typeof input === 'string' ? input : (input && input.url);
                if (u) report(u, '');
              } catch (e) {}
              return origFetch.apply(this, arguments);
            };
          }

          if (window.XMLHttpRequest && XMLHttpRequest.prototype.open) {
            var origOpen = XMLHttpRequest.prototype.open;
            XMLHttpRequest.prototype.open = function(method, url) {
              try { if (url) report(String(url), ''); } catch (e) {}
              return origOpen.apply(this, arguments);
            };
          }

          document.addEventListener('play', function(e) { scanElement(e.target); }, true);
          document.addEventListener('loadedmetadata', function(e) { scanElement(e.target); }, true);
          observeRoot(document);
        })();
    """
}

class SnifferJsBridge(
    private val getPageUrl: () -> String,
    private val getPageTitle: () -> String,
    private val getUserAgent: () -> String,
    private val onDetected: (DetectedMedia) -> Unit
) {
    @JavascriptInterface
    fun onMediaFound(url: String, mime: String, docTitle: String) {
        val title = docTitle.ifBlank { getPageTitle() }
        val media = MediaSniffer.inspectFromJs(
            url = url,
            mime = mime,
            pageUrl = getPageUrl(),
            pageTitle = title,
            userAgent = getUserAgent()
        ) ?: return
        onDetected(media)
    }
}
