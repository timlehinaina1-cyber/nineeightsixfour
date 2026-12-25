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

    private val probeIgnoreExtensions = setOf(
        "js", "css", "png", "jpg", "jpeg", "gif", "webp", "svg", "ico",
        "woff", "woff2", "ttf", "otf", "vtt", "srt", "key", "m4s", "ts"
    )

    private val probeKeywords = listOf(
        "videoplayback", "mime=video", "manifest", "playlist",
        "hls", "m3u8", "mpd", "master", "stream", "media",
        "fmrpl", "tiktikpx", "finished.txt"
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

        val accept = headerValue(request.requestHeaders, "Accept")?.lowercase().orEmpty()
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

    /**
     * Returns true for ambiguous non-static, non-ad requests that may be extensionless
     * or fake-extension video streams (e.g. Range requests, /videoplayback, /manifest, etc.)
     * so we can run a lightweight async MediaProbe.
     */
    fun shouldProbeRequest(request: WebResourceRequest): Boolean {
        val url = request.url?.toString() ?: return false
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        if (request.isForMainFrame) return false

        val host = request.url.host?.lowercase().orEmpty()
        if (adDomainKeywords.any { host.contains(it) }) return false

        val lowerUrl = url.lowercase()
        val path = request.url.path?.lowercase().orEmpty()
        val ext = path.substringAfterLast('.', "")

        val hasRangeHeader = request.requestHeaders.keys.any { it.equals("Range", ignoreCase = true) }
        if (hasRangeHeader) {
            if (ext in probeIgnoreExtensions && !lowerUrl.contains("m3u8") && !lowerUrl.contains("mpd")) {
                return false
            }
            return true
        }

        // Skip obvious static assets when there is no Range header
        if (ext in ignoredExtensions && !lowerUrl.contains("m3u8") && !lowerUrl.contains("mpd")) {
            return false
        }

        // Allow probing disguised HLS playlists served with .txt extension (e.g. soccerfull.net /fmrpl/*.txt)
        if (path.endsWith(".txt") && !path.endsWith("robots.txt") && !path.endsWith("ads.txt")) {
            return true
        }

        return probeKeywords.any { lowerUrl.contains(it) }
    }

    fun buildHeadersForRequest(
        request: WebResourceRequest,
        pageUrl: String,
        userAgent: String
    ): Map<String, String> {
        val url = request.url?.toString().orEmpty()
        return buildHeaders(
            url = url,
            pageUrl = pageUrl,
            userAgent = userAgent,
            requestHeaders = request.requestHeaders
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
        val lowerMime = mimeOrAccept.lowercase()

        // Allow explicit MIME types from JS response hooks even for fake extensions (e.g. .jpg/.txt)
        if (lowerMime.contains("mpegurl")) return MediaType.HLS
        if (lowerMime.contains("dash+xml")) return MediaType.DASH
        if (lowerMime.startsWith("video/") && !lowerMime.contains("mp2t")) return MediaType.DIRECT_VIDEO

        if (ext in ignoredExtensions && !lowerUrl.contains(".m3u8") && !lowerUrl.contains(".mpd")) {
            return null
        }

        if (
            path.endsWith(".m3u8") ||
            lowerUrl.contains(".m3u8?") ||
            lowerUrl.contains("format=m3u8")
        ) {
            return MediaType.HLS
        }

        if (
            path.endsWith(".mpd") ||
            lowerUrl.contains(".mpd?")
        ) {
            return MediaType.DASH
        }

        if (
            path.endsWith(".mp4") ||
            path.endsWith(".m4v") ||
            path.endsWith(".webm") ||
            lowerUrl.contains(".mp4?") ||
            lowerUrl.contains(".webm?")
        ) {
            return MediaType.DIRECT_VIDEO
        }

        return null
    }

    private fun headerValue(headers: Map<String, String>, name: String): String? {
        return headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    private fun buildHeaders(
        url: String,
        pageUrl: String,
        userAgent: String,
        requestHeaders: Map<String, String>
    ): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        map["User-Agent"] = headerValue(requestHeaders, "User-Agent") ?: userAgent

        val referer = headerValue(requestHeaders, "Referer") ?: pageUrl.takeIf { it.startsWith("http") }
        if (!referer.isNullOrBlank()) {
            map["Referer"] = referer
        }

        // Only preserve Origin if WebView actually sent it (fabricating Origin causes 403/404 on many CDNs)
        val origin = headerValue(requestHeaders, "Origin")
        if (!origin.isNullOrBlank()) {
            map["Origin"] = origin
        }

        val authorization = headerValue(requestHeaders, "Authorization")
        if (!authorization.isNullOrBlank()) {
            map["Authorization"] = authorization
        }

        val cookies = headerValue(requestHeaders, "Cookie") ?: runCatching {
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
     * - Resets seen map whenever location.href changes (SPA multi-video support)
     * - Scans <video>/<source> elements (including inside open Shadow DOMs via attachShadow hook)
     * - Hooks fetch() responses & XMLHttpRequest load events to inspect final URL, Content-Type,
     *   and #EXTM3U / <MPD magic prefixes
     * - Scans performance.getEntriesByType('resource') for streams loaded before injection
     * - Exposes window.__9864Rescan() for SPA route changes
     */
    const val INJECTED_SNIFFER_JS: String = """
        (function() {
          if (window.__9864SnifferInstalled) {
            if (window.__9864Rescan) window.__9864Rescan();
            return;
          }
          window.__9864SnifferInstalled = true;
          var bridge = window.NineEightSixFourBridge;
          if (!bridge || typeof bridge.onMediaFound !== 'function') return;

          var lastHref = location.href;
          var seen = Object.create(null);

          function resetIfNavigated() {
            if (location.href !== lastHref) {
              lastHref = location.href;
              seen = Object.create(null);
            }
          }

          function report(url, mime) {
            try {
              resetIfNavigated();
              if (!url || typeof url !== 'string') return;
              var abs = new URL(url, location.href).href;
              if (!/^https?:\/\//i.test(abs)) return;
              var key = abs + '|' + (mime || '');
              if (seen[key]) return;
              var hasExt = /\.(m3u8|mpd|mp4|m4v|webm)(?:$|[?#])/i.test(abs);
              var hasMime = mime && /(mpegurl|dash\+xml|^video\/(?!mp2t))/i.test(mime);
              if (!hasExt && !hasMime) return;
              seen[key] = true;
              seen[abs + '|'] = true;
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

          function scanPerformance() {
            try {
              if (!window.performance || !performance.getEntriesByType) return;
              var entries = performance.getEntriesByType('resource');
              for (var i = 0; i < entries.length; i++) {
                var e = entries[i];
                if (e && e.name) report(e.name, '');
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

          window.__9864Rescan = function() {
            resetIfNavigated();
            scanRoot(document);
            scanPerformance();
          };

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
              var p = origFetch.apply(this, arguments);
              try {
                if (p && typeof p.then === 'function') {
                  p.then(function(res) {
                    try {
                      if (!res) return;
                      var ct = res.headers && res.headers.get ? (res.headers.get('content-type') || '') : '';
                      var finalUrl = res.url || '';
                      if (finalUrl && ct) {
                        report(finalUrl, ct);
                      } else if (finalUrl) {
                        report(finalUrl, '');
                      }
                    } catch (e) {}
                  }, function() {});
                }
              } catch (e) {}
              return p;
            };
          }

          if (window.XMLHttpRequest && XMLHttpRequest.prototype.open) {
            var origOpen = XMLHttpRequest.prototype.open;
            XMLHttpRequest.prototype.open = function(method, url) {
              try {
                if (url) report(String(url), '');
                if (!this.__9864Hooked) {
                  this.__9864Hooked = true;
                  this.addEventListener('load', function() {
                    try {
                      var resUrl = this.responseURL || '';
                      var ct = this.getResponseHeader ? (this.getResponseHeader('content-type') || '') : '';
                      if (resUrl && ct) report(resUrl, ct);
                      if (resUrl && (!this.responseType || this.responseType === 'text')) {
                        var txt = this.responseText;
                        if (txt && txt.length > 6 && txt.length < 500000) {
                          var head = txt.slice(0, 64).trimStart();
                          if (head.indexOf('#EXTM3U') === 0) {
                            report(resUrl, 'application/vnd.apple.mpegurl');
                          } else if (head.indexOf('<MPD') === 0 || (head.indexOf('<?xml') === 0 && txt.slice(0, 300).indexOf('<MPD') >= 0)) {
                            report(resUrl, 'application/dash+xml');
                          }
                        }
                      }
                    } catch (e) {}
                  });
                }
              } catch (e) {}
              return origOpen.apply(this, arguments);
            };
          }

          document.addEventListener('play', function(e) { scanElement(e.target); }, true);
          document.addEventListener('loadedmetadata', function(e) { scanElement(e.target); }, true);
          observeRoot(document);
          scanPerformance();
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
