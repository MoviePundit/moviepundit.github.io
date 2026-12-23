package com.moviepundit.phone

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * Multi-layer ad, popunder, redirect & tracker blocker tailored for embedded streaming players.
 *
 * Layer 1: Network host & URL pattern blocking inside shouldInterceptRequest (returns empty 204).
 * Layer 2: Top-frame redirect firewall & strict popup window rejection (onCreateWindow -> false).
 * Layer 3: Injected JS Ad-Shield to neutralize window.open and remove transparent click-hijack overlays.
 */
object AdBlocker {

    private val EMPTY_BYTES = ByteArray(0)

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(EMPTY_BYTES))

    private val AD_DOMAINS: Set<String> = setOf(
        // Major ad & popunder networks common on streaming embeds
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com",
        "googletagmanager.com", "googletagservices.com", "adservice.google.com", "pagead2.googlesyndication.com",
        "popads.net", "popcash.net", "propellerads.com", "propellerclick.com", "propeller-tracking.com",
        "adsterra.com", "highperformanceformat.com", "highcpmgate.com", "effectivegatecpm.com",
        "profitabledisplaynetwork.com", "profitableratecpm.com", "topcreativeformat.com",
        "exoclick.com", "exosrv.com", "realsrv.com", "syndication.exoclick.com", "magsrv.com",
        "hilltopads.net", "hilltopads.com", "monetag.com", "al5sm.com", "onclckmn.com",
        "onclickads.net", "onclickalgo.com", "onclickmax.com", "onclickperformance.com",
        "juicyads.com", "trafficjunky.net", "trafficfactory.biz", "trafficstars.com",
        "adcash.com", "acscdn.com", "acint.net", "adnxs.com", "adform.net", "adsrvr.org",
        "bidvertiser.com", "clickadu.com", "clickaine.com", "evadav.com", "galaksion.com",
        "mgid.com", "taboola.com", "outbrain.com", "revcontent.com", "zergnet.com",
        "criteo.com", "criteo.net", "pubmatic.com", "openx.net", "rubiconproject.com",
        "smartadserver.com", "casalemedia.com", "media.net", "amazon-adsystem.com",
        "scorecardresearch.com", "quantserve.com", "histats.com", "amung.us", "whos.amung.us",
        "statcounter.com", "hotjar.com", "yandex.ru", "mc.yandex.ru", "an.yandex.ru",
        "a-ads.com", "coinzilla.com", "coinhive.com", "jsecoin.com", "cryptoloot.pro",
        "pushwoosh.com", "onesignal.com", "izooto.com", "pushengage.com", "richpush.co",
        "dolohen.com", "auqeq.com", "vo2e.com", "tzegilo.com", "glizauvo.net", "thaudray.com",
        "steepto.com", "ouo.io", "shorte.st", "adf.ly", "bc.vc", "linkvertise.com",
        "detour.ws", "rtmark.net", "bet365.com", "1xbet.com", "melbet.com", "mostbet.com",
        "parimatch.com", "stake.com", "badoo.com", "stripchat.com", "chaturbate.com",
        "livejasmin.com", "bongacams.com", "camsoda.com", "imlive.com",
        "tsyndicate.com", "syndication.dynsrvtbg.com", "s.magsrv.com", "a.realsrv.com",
        "cdn.popmyads.com", "popmyads.com", "admaven.com", "d1f05vr3sjsuy7.cloudfront.net",
        "poperblocker.com", "inpagepush.com", "notix.io", "alwingulla.com", "vebadu.com",
        "nap5k.com", "pertawee.net", "pertawee.com", "grookad.com", "propu.sh",
        "adtrue.com", "adspyglass.com", "bidr.io", "clarity.ms", "bat.bing.com",
        "connect.facebook.net", "pixel.facebook.com", "ads.twitter.com", "analytics.tiktok.com",
        "dtscout.com", "spotxchange.com", "teads.tv", "sharethrough.com", "yieldmo.com",
        "triplelift.com", "indexexchange.com", "33across.com", "sovrn.com", "lijit.com",
        "infolinks.com", "viglink.com", "skimlinks.com", "buysellads.com", "carbonads.com",
        "a-mo.net", "serving-sys.com", "eyeota.net", "demdex.net", "bluekai.com",
        "krxd.net", "rlcdn.com", "mathtag.com", "tapad.com", "turn.com",
        "moatads.com", "doubleverify.com", "ias.com", "adsafeprotected.com",
        "adsco.re", "bidgear.com", "cleverwebserver.com", "dexpredict.com",
        "ezoic.net", "gumgum.com", "kargo.com", "nativo.com", "undertone.com",
        "vlitag.com", "wpadmngr.com", "zoho.com", "zedo.com"
    )

    private val STRICT_URL_PATTERNS: List<Regex> = listOf(
        Regex("([/.?&_-])(popunder|pop_under|clickunder|adserver|adservice|adbanner|adsense|adsterra|propeller|exoclick|monetag|juicyads|histats)([/.?&_-]|$)", RegexOption.IGNORE_CASE),
        Regex("([/.?&_-])(banner_ad|video_ad|preroll|midroll|vast\\.xml|vpaid|interstitial|push-notification|inpagepush)([/.?&_-]|$)", RegexOption.IGNORE_CASE),
        Regex("([/.?&_-])(pop\\.js|ads\\.js|popunder\\.js)([/.?&_-]|$)", RegexOption.IGNORE_CASE)
    )

    private val SAFE_STREAM_HINTS: List<String> = listOf(
        ".m3u8", ".m3u", ".mpd", ".ts", ".mp4", ".webm", ".mkv", ".vtt", ".srt",
        "manifest", "master.txt", "playlist", "subtitle", "tmdb.org", "themoviedb.org"
    )

    fun isBlockedRequest(urlStr: String, mode: AdBlockMode): Boolean {
        if (mode == AdBlockMode.OFF) return false
        val lower = urlStr.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false

        val uri = try {
            Uri.parse(urlStr)
        } catch (_: Exception) {
            return false
        }
        val host = uri.host?.lowercase(Locale.US)?.removePrefix("www.") ?: return false

        // Always allow actual HLS/MP4/DASH video segments and subtitles
        if (SAFE_STREAM_HINTS.any { lower.contains(it) }) return false

        // Layer 1A: Exact & subdomain match against ad/tracker blocklist
        if (matchesDomainSet(host, AD_DOMAINS)) return true

        // Layer 1B: Suspicious ad path keywords in STRICT mode
        if (mode == AdBlockMode.STRICT) {
            if (STRICT_URL_PATTERNS.any { it.containsMatchIn(lower) }) return true
            if (lower.contains("?zone=") || lower.contains("&zoneid=")) return true
        }
        return false
    }

    /**
     * Checks whether a top-frame navigation URL should be allowed.
     * Prevents embedded players from hijacking the whole WebView to spam/ad/apk sites.
     */
    fun isBlockedTopNavigation(urlStr: String, activeHost: String, mode: AdBlockMode): Boolean {
        val lower = urlStr.lowercase(Locale.US)
        // Never allow non-http schemes (intent://, market://, tg://, etc.)
        if (!lower.startsWith("http://") && !lower.startsWith("https://") && lower != "about:blank") {
            return true
        }
        if (mode == AdBlockMode.OFF || lower == "about:blank") return false
        if (isBlockedRequest(urlStr, mode)) return true

        if (mode == AdBlockMode.STRICT && activeHost.isNotBlank()) {
            val host = try {
                Uri.parse(urlStr).host?.lowercase(Locale.US)?.removePrefix("www.") ?: return false
            } catch (_: Exception) {
                return false
            }
            val cleanActive = activeHost.lowercase(Locale.US).removePrefix("www.")
            val sameFamily = host == cleanActive ||
                host.endsWith(".$cleanActive") ||
                cleanActive.endsWith(".$host")
            // Allow same host and known player embed sub-families; block random spam redirect hops
            if (!sameFamily && !isKnownPlayerHost(host)) {
                return true
            }
        }
        return false
    }

    private fun isKnownPlayerHost(host: String): Boolean {
        val roots = listOf(
            "vidlink.pro", "vidsrc.sh", "vidsrc.cc", "vidsrc.to", "vidsrc.me", "vidsrc.xyz", "vidsrc.net",
            "vidsrc.in", "vidsrc.pm", "vidsrc.vip", "vidsrc.su", "vidsrcme.ru", "vidsrc-embed.ru",
            "vidsrc-embed.su", "vidsrc.mov", "cloudnestra.com", "rcp.", "autoembed.me", "autoembed.cc",
            "autoembed.co", "vidfast.vc", "vidfast.pro", "embed.su", "2embed.cc", "2embed.skin",
            "multiembed.mov", "streamingnow.mov", "superembed.stream", "streambucket.net",
            "player.videasy.to", "videasy.net", "videostr.net", "vidcloud", "rabbitstream",
            "megacloud", "dokicloud", "filemoon", "doodstream", "streamwish", "mixdrop",
            "mp4upload", "vidplay", "embedmaster"
        )
        return roots.any { host.contains(it) }
    }

    private fun matchesDomainSet(host: String, set: Set<String>): Boolean {
        var current = host
        while (current.contains(".")) {
            if (set.contains(current)) return true
            current = current.substringAfter(".")
        }
        return false
    }

    /**
     * Compact JS Ad-Shield injected into frames to block window.open popups, suppress dialogs,
     * and remove transparent full-screen click-hijack overlay divs while preserving video playback.
     */
    val JS_SHIELD: String = """
        (function() {
          if (window.__mpShieldLoaded) return;
          window.__mpShieldLoaded = true;

          function report() {
            try { if (window.MPShield && window.MPShield.onBlocked) window.MPShield.onBlocked(); } catch(e) {}
          }

          // Block popup tabs / popunders
          try {
            window.open = function() { report(); return null; };
          } catch(e) {}

          // Silence intrusive dialogs
          try {
            window.alert = function() {};
            window.confirm = function() { return false; };
            window.prompt = function() { return null; };
          } catch(e) {}

          // Block push notification prompts
          try {
            if (window.Notification) {
              Notification.requestPermission = function() { return Promise.resolve('denied'); };
            }
          } catch(e) {}

          // Inject CSS to hide common floating ad containers & overlays
          try {
            var style = document.createElement('style');
            style.id = '__mp_adblock_css';
            style.textContent = [
              'a[target="_blank"][href*="click"], a[target="_blank"][href*="track"],',
              'div[id*="popunder"], div[class*="popunder"], div[id*="ad-overlay"],',
              'div[class*="ad-overlay"], div[class*="adsterra"], div[id*="adsterra"],',
              'ins.adsbygoogle, iframe[src*="doubleclick"], iframe[src*="googlesyndication"],',
              'iframe[src*="exoclick"], iframe[src*="popads"], iframe[src*="propeller"] {',
              '  display: none !important; visibility: hidden !important; pointer-events: none !important;',
              '}'
            ].join('\n');
            (document.head || document.documentElement).appendChild(style);
          } catch(e) {}

          // Sweep transparent full-screen click-hijack overlays (no video/iframe inside)
          function sweepOverlays() {
            try {
              var vw = window.innerWidth || 1280;
              var vh = window.innerHeight || 720;
              var nodes = document.querySelectorAll('div, a');
              for (var i = 0; i < nodes.length; i++) {
                var el = nodes[i];
                if (!el || el.dataset.__mpChecked) continue;
                var cs = window.getComputedStyle(el);
                if (cs.position !== 'fixed' && cs.position !== 'absolute') continue;
                var z = parseInt(cs.zIndex, 10) || 0;
                if (z < 999) continue;
                var rect = el.getBoundingClientRect();
                var coversScreen = rect.width >= vw * 0.75 && rect.height >= vh * 0.75;
                if (!coversScreen) continue;
                var hasMedia = el.querySelector('video, iframe, button, input');
                var isInvisible = parseFloat(cs.opacity) < 0.08 || cs.backgroundColor === 'rgba(0, 0, 0, 0)' || cs.backgroundColor === 'transparent';
                if (!hasMedia && isInvisible) {
                  el.style.pointerEvents = 'none';
                  el.style.display = 'none';
                  el.dataset.__mpChecked = '1';
                  report();
                }
              }
            } catch(e) {}
          }

          setTimeout(sweepOverlays, 600);
          setTimeout(sweepOverlays, 1800);
          setInterval(sweepOverlays, 3500);
        })();
    """.trimIndent()
}
