package id.vamos.agent.browser

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProxyConfig as WebKitProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import id.vamos.agent.MuseAccount
import id.vamos.agent.ProfileGate
import id.vamos.agent.QuotaStore
import id.vamos.agent.AccountStore
import id.vamos.agent.parseAccountQuotaJson
import id.vamos.agent.network.AccountLanes
import id.vamos.agent.network.AccountNetworkControl
import id.vamos.agent.network.AccountNetworkSettings
import id.vamos.agent.network.AccountNetworkSettingsStore
import id.vamos.agent.network.LoopbackProxyRegistry
import id.vamos.agent.network.NetworkSupervisorService
import id.vamos.agent.network.mergeAccountNetworkSettings
import id.vamos.agent.network.AccountNetworkMode
import id.vamos.agent.network.AccountNetworkState
import id.vamos.agent.network.BrowserSlots
import id.vamos.agent.network.ProxyConfig
import id.vamos.agent.network.ProxyType
import java.util.concurrent.Executors

/*
 * P4.1 spike: one browser process per account slot.
 *
 * ProxyController overrides apply process-wide, so per-account proxy is
 * only real if the account's WebView lives in its own process. Two slots
 * are declared in the manifest (:browser_a, :browser_b), each with its own
 * WebView data directory (VamosApplication sets the suffix before any
 * WebView exists). Network mode/on-off/emergency-disconnect here affect
 * ONLY the account shown in this process — never the other slot.
 *
 * Fail closed: proxy without config, unsupported proxy override, tunnel
 * without an approved endpoint, network off, and emergency disconnect all
 * hold the page instead of silently loading direct.
 */

// Same light palette as the ruang web / MainActivity: one visual source.
private val Bg = Color(0xFFE9EEF6)
private val Ink = Color(0xFF162033)
private val Panel = Color.White
private val Amber = Color(0xFFF5A623)
private val Paper = Color(0xFF162033)
private val Muted = Color(0xFF68778D)
private val Danger = Color(0xFFD64541)

private const val MUSE_HOME = "https://muse.ai"

private const val QUOTA_BRIDGE_NAME = "VamosQuotaBridge"

/*
 * Auto-approve (opt-in per account, default off): when the owner turned
 * it on for this account in the account popup, permission cards in this
 * account's own Muse session ("Izinkan" / "Allow" / "Setujui") are
 * clicked automatically. Exact button text only, never "Tolak"/"Deny",
 * and only on muse.ai. This is the owner's explicit per-account
 * choice; with the toggle off nothing is ever clicked.
 */
private val AUTO_APPROVE_JS = """
(function () {
  var host = location.hostname || '';
  if (host !== 'muse.ai' && host.slice(-8) !== '.muse.ai') return;
  if (window.__vamosAutoApprove) return;
  window.__vamosAutoApprove = true;
  var labels = ['izinkan', 'allow', 'setujui', 'approve'];
  function scan() {
    var els = document.querySelectorAll('button, [role="button"]');
    for (var i = 0; i < els.length; i++) {
      var t = (els[i].innerText || els[i].textContent || '').trim().toLowerCase();
      if (labels.indexOf(t) !== -1 && !els[i].disabled) { els[i].click(); return; }
    }
  }
  scan();
  setInterval(scan, 1500);
})();
""".trimIndent()

/*
 * Quota read, proven against the public peraja/muse-multi source
 * (MIT, checked 2026-12-13) as technical reference only; this script is
 * Vamos's own implementation of the same muse.ai protocol:
 *
 * muse.ai is a Next.js app. Its subscription/quota data comes from the
 * `fetchSubscriptionAction` server action: a same-origin POST to the
 * current path (or "/") with header `Next-Action: <action id>`, body
 * `[{"includeAgreement":false}]`, and the session cookie attached via
 * credentials:'include'. The action id is not a stable public API: it is
 * resolved at runtime by discovering the lazy settings chunk among the
 * page's /_next/static/ chunks (both static/chunks and
 * static/immutable/chunks layouts); the id rotates every deploy, so it
 * is cached only after a successful read and rediscovered on 400/404/409.
 *
 * The response is React Server Components text; one line is JSON holding
 * `subscription` with usage.percentUsed, usage.resetsAt (epoch seconds),
 * statusSubtitle, usageRowLabel/usageRowValueLabel and
 * topupRowLabel/topupRowValueLabel/topupTotal/topupBalance.
 *
 * Runs at most once per 30s per page, retries once after 3s (session may
 * still be warming up right after login), and emits only when a weekly
 * or additional percentage was actually reported.
 */
private val QUOTA_SYNC_JS = """
(function () {
  var host = location.hostname || '';
  if (host !== 'muse.ai' && host.slice(-8) !== '.muse.ai') return;
  var now = Date.now();
  // Watchdog: a hung fetch must never latch busy forever (that was a
  // root cause: one stuck discovery blocked every later read, even the
  // settings-dialog scrape). A run older than 55s is abandoned.
  if (window.__vamosQuotaBusy && window.__vamosQuotaBusySince &&
      now - window.__vamosQuotaBusySince < 55000) return;
  if (window.__vamosQuotaLastOk && now - window.__vamosQuotaLastOk < 15000) return;
  window.__vamosQuotaBusy = true;
  window.__vamosQuotaBusySince = now;

  function fail(reason) {
    window.__vamosQuotaBusy = false;
    try {
      if (window.VamosQuotaBridge && window.VamosQuotaBridge.onQuotaError) {
        window.VamosQuotaBridge.onQuotaError(reason);
      }
    } catch (e) {}
  }
  function clampPct(n) {
    n = Math.round(n);
    return n < 0 ? 0 : (n > 100 ? 100 : n);
  }
  function done(quota, id) {
    window.__vamosQuotaBusy = false;
    window.__vamosQuotaLastOk = Date.now();
    if (id) {
      try { localStorage.setItem('vamosQuotaActionId', id); } catch (e) {}
    }
    if (window.VamosQuotaBridge && window.VamosQuotaBridge.onQuota) {
      window.VamosQuotaBridge.onQuota(JSON.stringify(quota));
    }
  }

  function quotaFromSubscription(sub) {
    if (!sub || typeof sub !== 'object') return null;
    var usage = sub.usage || {};
    var weeklyUsed = null;
    if (typeof usage.percentUsed === 'number') {
      weeklyUsed = clampPct(usage.percentUsed);
    } else if (typeof sub.usageRowValueLabel === 'string') {
      var wm = sub.usageRowValueLabel.match(/(\d{1,3})\s*%/);
      if (wm) weeklyUsed = clampPct(parseInt(wm[1], 10));
    }
    var resetText = '';
    if (typeof sub.statusSubtitle === 'string' && sub.statusSubtitle.trim()) {
      resetText = sub.statusSubtitle
        .replace(/^weekly\s+limit\s+resets?(?:\s+on)?\s+/i, '')
        .replace(/^batas\s+mingguan\s+diatur\s+ulang\s+pada\s+/i, '')
        .replace(/^resets?(?:\s+on)?\s+/i, '')
        .trim();
    } else if (typeof usage.resetsAt === 'number' && usage.resetsAt > 0) {
      var ms = usage.resetsAt > 100000000000 ? usage.resetsAt : usage.resetsAt * 1000;
      resetText = new Date(ms).toLocaleDateString('en-US', { month: 'short', day: 'numeric' });
    }
    var planName = '';
    if (typeof sub.usageRowLabel === 'string' && sub.usageRowLabel.trim()) {
      planName = sub.usageRowLabel.trim();
    } else if (sub.tier && typeof sub.tier.name === 'string') {
      planName = sub.tier.name.trim();
    }
    var addUsed = null;
    var addLeft = '';
    if (typeof sub.topupRowValueLabel === 'string' && sub.topupRowValueLabel.trim()) {
      var am = sub.topupRowValueLabel.match(/(\d{1,3})\s*%\s*(?:used|digunakan)(?:\s*\(([^)]+)\))?/i);
      if (am) {
        addUsed = clampPct(parseInt(am[1], 10));
        if (am[2]) addLeft = am[2].trim();
      } else {
        addLeft = sub.topupRowValueLabel.trim();
      }
    }
    if (addUsed === null && typeof sub.topupTotal === 'number' &&
        sub.topupTotal > 0 && typeof sub.topupBalance === 'number') {
      addUsed = clampPct((1 - sub.topupBalance / sub.topupTotal) * 100);
    }
    if (weeklyUsed === null && addUsed === null) return null;
    return {
      planName: planName,
      weeklyUsedPercent: weeklyUsed,
      weeklyResetText: resetText,
      additionalUsedPercent: addUsed,
      additionalLeftText: addLeft,
      additionalTotalTokens: (typeof sub.topupTotal === 'number' && sub.topupTotal > 0) ? Math.round(sub.topupTotal) : null,
      additionalBalanceTokens: (typeof sub.topupBalance === 'number' && sub.topupBalance >= 0) ? Math.round(sub.topupBalance) : null,
      additionalPermanent: !!sub.topupRowLabel
    };
  }

  function findSubscription(node, depth) {
    if (!node || typeof node !== 'object' || depth > 8) return null;
    if (node.subscription && typeof node.subscription === 'object') {
      var q = quotaFromSubscription(node.subscription);
      if (q) return q;
    }
    if (node.usage && typeof node.usage.percentUsed === 'number') {
      var q2 = quotaFromSubscription(node);
      if (q2) return q2;
    }
    for (var k in node) {
      var found = findSubscription(node[k], depth + 1);
      if (found) return found;
    }
    return null;
  }

  function quotaFromRscText(rawText) {
    if (!rawText) return null;
    // Flight payloads in page HTML escape quotes (\"percentUsed\");
    // unescape before looking, or embedded quota is invisible.
    var text = rawText.replace(/\\u0022/g, '"').replace(/\\"/g, '"');
    if (text.indexOf('percentUsed') === -1) return null;
    var lines = text.split(/\r?\n/);
    for (var i = 0; i < lines.length; i++) {
      var line = lines[i].trim();
      var colon = line.indexOf(':');
      var jsonPart = (colon > 0 && colon <= 4) ? line.slice(colon + 1) : line;
      if (jsonPart.charAt(0) !== '{' && jsonPart.charAt(0) !== '[') continue;
      try {
        var quota = findSubscription(JSON.parse(jsonPart), 0);
        if (quota) return quota;
      } catch (e) {}
    }
    var m = text.match(/"percentUsed"\s*:\s*(\d{1,3}(?:\.\d+)?)/);
    if (m) {
      return { planName: '', weeklyUsedPercent: clampPct(parseFloat(m[1])),
        weeklyResetText: '', additionalUsedPercent: null,
        additionalLeftText: '', additionalTotalTokens: null,
        additionalBalanceTokens: null, additionalPermanent: false };
    }
    return null;
  }

  // Cheap first pass: the subscription payload or the settings dialog
  // may already be in the page. No network, no chunk scan.
  function scrapePage() {
    try {
      var html = document.documentElement.innerHTML || '';
      var q = quotaFromRscText(html);
      if (q) return q;
      var text = (document.body && document.body.innerText) || '';
      var plan = text.match(/(Paket gratis|Free plan|Paket [A-Za-z]+)\s*\n/);
      var weekly = text.match(/(\d{1,3})\s*%\s*(?:digunakan|used)/i);
      var resetId = text.match(/diatur ulang pada\s+(\d{1,2}\s*[A-Za-z]{3,9})/i) ||
        text.match(/diatur ulang pada\s+([^\n]+)/i);
      var resetEn = text.match(/resets?(?:\s+on)?\s+([A-Z][a-z]{2,8}\s+\d{1,2})/);
      var add = text.match(/Token tambahan[\s\S]{0,120}?(\d{1,3})\s*%\s*(?:digunakan|used)(?:\s*\(([^)]+)\))?/i) ||
        text.match(/Additional tokens[\s\S]{0,120}?(\d{1,3})\s*%\s*used(?:\s*\(([^)]+)\))?/i);
      if (weekly && (resetId || resetEn || plan)) {
        return { planName: plan ? plan[1] : '',
          weeklyUsedPercent: clampPct(parseInt(weekly[1], 10)),
          weeklyResetText: resetId ? resetId[1].replace(/\s+/g, ' ').trim() : (resetEn ? resetEn[1] : ''),
          additionalUsedPercent: add ? clampPct(parseInt(add[1], 10)) : null,
          additionalLeftText: add && add[2] ? add[2].replace(/\s+/g, ' ').trim() : '',
          additionalTotalTokens: null, additionalBalanceTokens: null,
          additionalPermanent: /Tidak pernah kedaluwarsa|Never expires/i.test(text) };
      }
    } catch (e) {}
    return null;
  }

  // Exact action id, the proven muse-multi/CodexBar pattern: the
  // compiled settings chunk holds
  // createServerReference("<id>", ..., "fetchSubscriptionAction"),
  // so the id sits immediately before the action name. The old
  // nearest-hex-to-marker scan stopped at the first chunk mentioning
  // percentUsed and tried unrelated ids, never reaching the settings
  // chunk -- that is why quota never read on awang's phone.
  function exactActionId(txt) {
    if (!txt) return null;
    var m = txt.match(/["']([0-9a-f]{40,42})["'][^;\n]{0,200}"fetchSubscriptionAction"/);
    return m ? m[1] : null;
  }

  function chunkUrlsFromText(txt) {
    var urls = [];
    var re = /_next\/static\/(?:immutable\/)?chunks\/[A-Za-z0-9._\-\/%]+\.js/g;
    var m;
    while ((m = re.exec(txt)) !== null) urls.push('/' + m[0]);
    return urls;
  }

  function fetchText(url, ms, withCreds) {
    var ctrl = null;
    var timer = null;
    try {
      ctrl = new AbortController();
      timer = setTimeout(function () { ctrl.abort(); }, ms);
    } catch (e) {}
    return fetch(url, { cache: withCreds ? 'default' : 'force-cache',
        credentials: withCreds ? 'include' : 'omit',
        signal: ctrl ? ctrl.signal : undefined })
      .then(function (res) { return res.ok ? res.text() : ''; })
      .catch(function () { return ''; })
      .then(function (t) { if (timer) clearTimeout(timer); return t; });
  }

  function priority(u) {
    return /settings|subscription|billing|plan|account|profile/i.test(u) ? 0 : 1;
  }

  function scanChunks(urls, cap, deadline) {
    var seen = {};
    var queue = [];
    urls.forEach(function (u) { if (u && !seen[u]) { seen[u] = 1; queue.push(u); } });
    queue.sort(function (a, b) { return priority(a) - priority(b); });
    queue = queue.slice(0, cap);
    var refs = [];
    function batch(i) {
      if (i >= queue.length || Date.now() > deadline) {
        return Promise.resolve({ ids: [], refs: refs });
      }
      var slice = queue.slice(i, i + 16);
      return Promise.all(slice.map(function (u) { return fetchText(u, 6000); }))
        .then(function (texts) {
          for (var j = 0; j < texts.length; j++) {
            var id = exactActionId(texts[j]);
            if (id) return { ids: [id], refs: refs };
            chunkUrlsFromText(texts[j]).forEach(function (r) {
              if (!seen[r]) { seen[r] = 1; refs.push(r); }
            });
          }
          return batch(i + 16);
        });
    }
    return batch(0);
  }

  function discoverActionIds() {
    var deadline = Date.now() + 45000;
    var urls = [];
    document.querySelectorAll('script[src], link[href]').forEach(function (el) {
      var u = el.src || el.href || '';
      if (u.indexOf('/_next/static/') !== -1 && u.slice(-3) === '.js') urls.push(u);
    });
    try {
      performance.getEntriesByType('resource').forEach(function (e) {
        if (e.name.indexOf('/_next/static/') !== -1 && e.name.slice(-3) === '.js') {
          urls.push(e.name);
        }
      });
    } catch (e) {}
    return fetchText(location.pathname || '/', 10000, true)
      .then(function (t) { return t; })
      .then(function (html) { return html; })
      .then(function (html) { return { text: function () { return Promise.resolve(html); }, ok: !!html }; })
      .then(function (res) { return res.ok ? res.text() : ''; })
      .catch(function () { return ''; })
      .then(function (html) {
        chunkUrlsFromText(html).forEach(function (u) { urls.push(u); });
        return scanChunks(urls, 96, deadline);
      })
      .then(function (r) {
        if (r.ids.length) return r.ids;
        return scanChunks(r.refs, 48, deadline).then(function (r2) { return r2.ids; });
      });
  }

  function postAction(actionId) {
    var paths = [location.pathname || '/'];
    if (paths[0] !== '/') paths.push('/');
    var chain = Promise.resolve(null);
    paths.forEach(function (path) {
      chain = chain.then(function (prev) {
        if (prev && prev.quota) return prev;
        var ctrl = null; var timer = null;
        try { ctrl = new AbortController();
          timer = setTimeout(function () { ctrl.abort(); }, 12000); } catch (e) {}
        return fetch(path, {
          method: 'POST',
          signal: ctrl ? ctrl.signal : undefined,
          credentials: 'include',
          headers: {
            'Accept': 'text/x-component',
            'Content-Type': 'text/plain;charset=UTF-8',
            'Next-Action': actionId
          },
          body: JSON.stringify([{ includeAgreement: false }])
        }).then(function (res) {
          if (timer) clearTimeout(timer);
          if (res.status === 400 || res.status === 404 || res.status === 409) {
            return { stale: true };
          }
          if (!res.ok) return { error: res.status };
          return res.text().then(function (t) {
            var q = quotaFromRscText(t);
            return q ? { quota: q } : { error: 'parse' };
          });
        }).catch(function () { if (timer) clearTimeout(timer);
          return { error: 'network' }; });
      });
    });
    return chain;
  }

  // Intercept the page's own fetch responses (muse-multi does this):
  // when the user opens Muse Settings, the page itself calls
  // fetchSubscriptionAction and the RSC response carries the quota.
  // Cloning that response reads quota with zero guessing.
  if (!window.__vamosQuotaFetchWrapped && window.fetch) {
    window.__vamosQuotaFetchWrapped = true;
    var rawFetch = window.fetch.bind(window);
    window.__vamosRawFetch = rawFetch;
    window.fetch = function () {
      var p = rawFetch.apply(window, arguments);
      try {
        p.then(function (res) {
          try {
            if (!res || !res.clone) return;
            var ct = '';
            try { ct = res.headers.get('content-type') || ''; } catch (e) {}
            if (ct.indexOf('text/x-component') === -1) return;
            res.clone().text().then(function (t) {
              if (t && t.indexOf('subscription') !== -1 &&
                  t.indexOf('percentUsed') !== -1) {
                var q = quotaFromRscText(t);
                if (q) done(q, null);
              }
            }).catch(function () {});
          } catch (e) {}
        }).catch(function () {});
      } catch (e) {}
      return p;
    };
  }

  if (!window.__vamosQuotaObserver && typeof MutationObserver !== 'undefined') {
    window.__vamosQuotaObserver = true;
    var pending = null;
    var obs = new MutationObserver(function () {
      if (pending) return;
      pending = setTimeout(function () {
        pending = null;
        var q = scrapePage();
        if (q) {
          var key = JSON.stringify(q);
          if (window.__vamosQuotaLastKey !== key) {
            window.__vamosQuotaLastKey = key;
            done(q, null);
          }
        }
      }, 700);
    });
    try { obs.observe(document.documentElement,
      { childList: true, subtree: true, characterData: true }); } catch (e) {}
  }
  var scraped = scrapePage();
  if (scraped) { done(scraped, null); return; }

  var cached = null;
  try { cached = localStorage.getItem('vamosQuotaActionId'); } catch (e) {}
  var first = cached ? postAction(cached) : Promise.resolve({ stale: true });
  first.then(function (r) {
    if (r && r.quota) { done(r.quota, cached); return null; }
    if (r && r.error && r.error !== 'parse') {
      fail('Kuota belum terbaca — muse.ai menolak bacaan (HTTP ' + r.error +
        '). Buka akun, pastikan sudah login, tunggu sebentar.');
      return null;
    }
    try { localStorage.removeItem('vamosQuotaActionId'); } catch (e) {}
    return discoverActionIds().then(function (ids) {
      // Last resort: the fallback action id muse-multi ships. It
      // rotates per deploy, so discovery above stays primary; a stale
      // fallback simply fails the POST and the error shows honestly.
      if (!ids.length) ids = ['406cd44441421b58cea8309747129141947de9f499'];
      if (!ids.length) {
        fail('Kuota belum terbaca — sumber kuota muse.ai tidak ketemu. ' +
          'Buka akun yang sudah login dan tunggu beberapa detik.');
        return null;
      }
      var chain = Promise.resolve(null);
      ids.forEach(function (id) {
        chain = chain.then(function (prev) {
          if (prev) return prev;
          return postAction(id).then(function (res) {
            return (res && res.quota) ? { quota: res.quota, id: id } : null;
          });
        });
      });
      return chain.then(function (hit) {
        if (hit) { done(hit.quota, hit.id); return; }
        fail('Kuota belum terbaca — muse.ai berubah. Buka akun yang ' +
          'sudah login, tunggu beberapa detik, cek lagi Monitor.');
      });
    });
  }).catch(function () {
    fail('Kuota belum terbaca — koneksi ke muse.ai gagal. Cek lagi Monitor sebentar lagi.');
  });
})();
""".trimIndent()


class AccountBrowserActivityA : AccountBrowserActivity()
class AccountBrowserActivityB : AccountBrowserActivity()

abstract class AccountBrowserActivity : ComponentActivity() {

    private lateinit var account: MuseAccount
    private var proxyConfig: ProxyConfig? = null
    private lateinit var control: AccountNetworkControl
    private var webView: WebView? = null
    private var profileAttached: Boolean = false
    private var pageLoaded: Boolean = false
    private val callbackExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var settingsStore: AccountNetworkSettingsStore
    private var refreshUi: () -> Unit = {}
    private var lane: Int = 0
    private var confirmEmergency: Boolean = true
    private var closeReceiver: BroadcastReceiver? = null
    // True only after THIS process set a proxy override. A fresh browser
    // process has none, so the first direct load must not wait on a
    // clearProxyOverride callback that may never arrive (blank page).
    private var proxyOverrideActive: Boolean = false
    private var pageLoading: Boolean = false
    private var pageError: String? = null
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var fileChooserLauncherHolder:
        androidx.activity.result.ActivityResultLauncher<Intent>? = null

    /**
     * Persist this account's desired settings after every change, so
     * closing the APK or leaving the app disturbs nothing: reopening
     * restores mode/on-off/auto-reconnect/emergency latch as saved.
     */
    private fun persistSettings() {
        if (::settingsStore.isInitialized && ::control.isInitialized) {
            settingsStore.save(control.snapshot(System.currentTimeMillis()))
        }
    }

    /**
     * Bounded auto-reconnect to the SAME configured endpoint. The
     * generation guard means off/emergency/mode-change cancels a pending
     * retry; other accounts live in other processes and never see it.
     */
    private fun scheduleReconnect(delayMillis: Long?) {
        if (delayMillis == null) return
        val generation = control.reconnectGeneration
        mainHandler.postDelayed({
            if (control.onReconnectDue(generation)) {
                syncNetwork(refreshUi)
            }
        }, delayMillis)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        account = MuseAccount(
            id = intent.getStringExtra(EXTRA_ACCOUNT_ID) ?: "",
            displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: "Akun",
            taskLabel = intent.getStringExtra(EXTRA_TASK_LABEL) ?: "",
            createdAtMillis = 0L,
        )

        if (intent.getBooleanExtra(EXTRA_DELETE_PROFILE, false)) {
            // Profile data lives in this slot's data directory, so deletion
            // must run here, not in the main process.
            ProfileGate.deleteProfile(account)
            finish()
            return
        }

        proxyConfig = readProxyConfig(intent, account.id)
        // Desired settings: account-card store (main process, via intent)
        // merged with this slot's store — the newer change wins, so
        // closing the APK changes nothing and a configured endpoint is
        // re-applied/reconnected on its own when the account reopens.
        settingsStore = AccountNetworkSettingsStore(
            this,
            BrowserSlots.slotFor(account.id),
        )
        val cardSettings = readCardSettings(intent, account.id)
        val restored = mergeAccountNetworkSettings(
            cardSettings,
            settingsStore.load(account.id),
        )
        lane = restored?.lane?.takeIf { it in 0 until AccountLanes.LANE_COUNT }
            ?: intent.getIntExtra(EXTRA_LANE, 0)
                .coerceIn(0, AccountLanes.LANE_COUNT - 1)
        control = AccountNetworkControl(
            accountId = account.id,
            hasProxyConfig = proxyConfig != null,
            proxyOverrideSupported =
                WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE),
            restored = restored,
            lane = lane,
        )
        val initialMode = if (restored != null) {
            AccountNetworkMode.NORMAL // already restored into control
        } else {
            runCatching {
                AccountNetworkMode.valueOf(
                    intent.getStringExtra(EXTRA_INITIAL_MODE) ?: "NORMAL"
                )
            }.getOrDefault(AccountNetworkMode.NORMAL)
        }

        confirmEmergency =
            intent.getBooleanExtra(EXTRA_CONFIRM_EMERGENCY, true)
        // "Tutup sesi" from Sesi & RAM: only this account's screen
        // closes; the saved session/profile stays untouched.
        closeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra(EXTRA_ACCOUNT_ID) == account.id) {
                    finish()
                }
            }
        }
        ContextCompat.registerReceiver(
            this,
            closeReceiver,
            IntentFilter(ACTION_CLOSE_SESSION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        val fileChooserLauncher = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts
                .StartActivityForResult()
        ) { result ->
            val uris = if (result.resultCode == RESULT_OK) {
                WebChromeClient.FileChooserParams.parseResult(
                    result.resultCode, result.data)
            } else null
            fileChooserCallback?.onReceiveValue(uris)
            fileChooserCallback = null
        }
        fileChooserLauncherHolder = fileChooserLauncher

        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Amber,
                    background = Bg,
                    surface = Panel,
                    onBackground = Paper,
                    onSurface = Paper,
                    onPrimary = Ink,
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Bg) {
                    BrowserScreen(initialMode)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        // Read quota right away (login may have finished while away) and
        // keep it fresh while open, no manual close/reopen needed.
        syncQuotaSoon()
        mainHandler.removeCallbacks(quotaTicker)
        mainHandler.postDelayed(quotaTicker, 20_000)
    }

    private fun autoApproveEnabled(): Boolean = runCatching {
        getSharedPreferences("vamos_ui", MODE_PRIVATE)
            .getStringSet("auto_approve_accounts", emptySet())
            ?.contains(account.id) == true
    }.getOrDefault(false)

    private fun injectAutoApprove(view: WebView) {
        if (autoApproveEnabled()) view.evaluateJavascript(AUTO_APPROVE_JS, null)
    }

    private val quotaTicker = object : Runnable {
        override fun run() {
            val view = webView
            if (view != null && control.mayLoadPage && isMuseHost(view.url)) {
                view.evaluateJavascript(QUOTA_SYNC_JS, null)
                injectAutoApprove(view)
            }
            mainHandler.postDelayed(this, 20_000)
        }
    }

    /** Quota attempts now and shortly after: SPA login finishes without a
     *  fresh page load, so one onPageFinished attempt is not enough. */
    private fun syncQuotaSoon() {
        val view = webView ?: return
        if (!control.mayLoadPage || !isMuseHost(view.url)) return
        view.evaluateJavascript(QUOTA_SYNC_JS, null)
        listOf(4_000L, 10_000L).forEach { delay ->
            mainHandler.postDelayed({
                val v = webView
                if (v != null && control.mayLoadPage && isMuseHost(v.url)) {
                    v.evaluateJavascript(QUOTA_SYNC_JS, null)
                }
            }, delay)
        }
    }

    override fun onPause() {
        mainHandler.removeCallbacks(quotaTicker)
        CookieManager.getInstance().flush()
        webView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        closeReceiver?.let { runCatching { unregisterReceiver(it) } }
        closeReceiver = null
        // Closing this screen/APK must not disturb the account's saved
        // proxy/tunnel settings: cancel only this process's pending
        // retry timer, keep settings on disk untouched for restore.
        mainHandler.removeCallbacksAndMessages(null)
        webView?.destroy()
        webView = null
        callbackExecutor.shutdown()
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebView(): WebView {
        webView?.let { return it }
        val view = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(android.graphics.Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            @Suppress("DEPRECATION")
            settings.databaseEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.setSupportMultipleWindows(true)
            settings.mediaPlaybackRequiresUserGesture = false
            settings.loadsImagesAutomatically = true
            settings.allowContentAccess = true
            // muse.ai login needs cookies incl. third-party auth cookies.
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            // Drop the "; wv" WebView marker: some sites serve a blank
            // page to embedded WebViews; present as mobile Chrome.
            settings.userAgentString = settings.userAgentString
                .replace("; wv)", ")").replace(" wv", "")
            // Receives this account's quota JSON from QUOTA_SYNC_JS.
            // The bridge re-checks the page host before storing anything.
            addJavascriptInterface(QuotaBridge(), QUOTA_BRIDGE_NAME)
            webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(
                    view: WebView, isDialog: Boolean, isUserGesture: Boolean,
                    resultMsg: android.os.Message?,
                ): Boolean {
                    // Auth popups navigate this same isolated WebView.
                    val transport = resultMsg?.obj as? WebView.WebViewTransport
                        ?: return false
                    transport.webView = view
                    resultMsg.sendToTarget()
                    return true
                }

                override fun onShowFileChooser(
                    webView: WebView,
                    filePathCallback: ValueCallback<Array<Uri>>,
                    fileChooserParams: FileChooserParams,
                ): Boolean {
                    fileChooserCallback?.onReceiveValue(null)
                    fileChooserCallback = filePathCallback
                    return try {
                        fileChooserLauncherHolder?.launch(
                            fileChooserParams.createIntent())
                        true
                    } catch (e: Exception) {
                        fileChooserCallback = null
                        false
                    }
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    pageLoading = true
                    if (url != null && url != "about:blank") pageError = null
                    refreshUi()
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    pageLoading = false
                    refreshUi()
                    // Read this account's token quota from its own
                    // logged-in muse.ai session, same-origin only.
                    if (control.mayLoadPage && isMuseHost(url)) {
                        syncQuotaSoon()
                        injectAutoApprove(view)
                    }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val scheme = request.url.scheme?.lowercase()
                    if (scheme == "https" || scheme == "http" ||
                        scheme == "about" || scheme == "data" || scheme == "blob"
                    ) return false
                    // intent:/tel:/mailto: etc. go to the system, never
                    // silently swallow the navigation into a blank page.
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    }
                    return true
                }

                override fun onReceivedSslError(
                    view: WebView, handler: SslErrorHandler, error: SslError,
                ) {
                    handler.cancel()
                    pageLoading = false
                    pageError = "Koneksi aman gagal. Periksa jam/tanggal HP, lalu coba lagi."
                    refreshUi()
                }

                override fun onRenderProcessGone(
                    view: WebView, detail: RenderProcessGoneDetail,
                ): Boolean {
                    // Renderer died (RAM): recreate instead of black page.
                    if (webView === view) {
                        (view.parent as? ViewGroup)?.removeView(view)
                        view.destroy()
                        webView = null
                        profileAttached = false
                        pageLoaded = false
                    }
                    pageLoading = false
                    pageError = "Halaman berhenti (memori). Ketuk Coba lagi."
                    refreshUi()
                    return true
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (!request.isForMainFrame) return
                    pageLoading = false
                    // Main-frame failure while this account's proxy was
                    // applied: bounded auto-reconnect to the same
                    // configured endpoint, page held meanwhile.
                    val delay = control.onConnectionLost(
                        "koneksi terputus"
                    )
                    if (delay != null) {
                        holdPage(view)
                        scheduleReconnect(delay)
                    } else {
                        // Direct mode: show the failure + retry instead
                        // of a silent black page.
"Halaman gagal dimuat. Periksa koneksi, lalu coba lagi."
                    }
                    refreshUi()
                }
            }
        }
        // Gate: isolated profile before any page load, same as before.
        profileAttached = ProfileGate.attachProfile(view, account)
        webView = view
        return view
    }

    private fun isMuseHost(url: String?): Boolean {
        val host = url?.let { runCatching { Uri.parse(it).host }.getOrNull() }
            ?: return false
        return host == "muse.ai" || host.endsWith(".muse.ai")
    }

    /**
     * Quota payloads from QUOTA_SYNC_JS. A JavascriptInterface is visible
     * to every page in this WebView, so the payload is only stored while
     * the visible page really is muse.ai; anything else is dropped.
     */
    private inner class QuotaBridge {
        @JavascriptInterface
        fun onQuota(json: String) {
            mainHandler.post {
                if (!isMuseHost(webView?.url)) return@post
                val quota = parseAccountQuotaJson(
                    json,
                    System.currentTimeMillis(),
                ) ?: return@post
                QuotaStore(this@AccountBrowserActivity).save(account.id, quota)
            }
        }

        @JavascriptInterface
        fun onQuotaError(reason: String) {
            mainHandler.post {
                if (!isMuseHost(webView?.url)) return@post
                // Never overwrite a good quota with an error note.
                val store = QuotaStore(this@AccountBrowserActivity)
                if (store.load(account.id) == null) {
                    store.saveError(account.id, reason)
                }
            }
        }
    }

    /**
     * Drive the runtime to match [control]'s state, then load or hold.
     * [refresh] recomposes the UI after async proxy callbacks.
     */
    private fun syncNetwork(refresh: () -> Unit) {
        persistSettings()
        val view = ensureWebView()
        if (!profileAttached) {
            refresh()
            return
        }
        when (control.state) {
            AccountNetworkState.Normal -> {
                stopForwarder(emergency = false)
                if (!proxyOverrideActive) {
                    // Fresh process: no override exists to clear. Load
                    // now; waiting for a clear callback here was a
                    // blank-page path.
                    loadHome(view)
                    refresh()
                } else {
                    var loaded = false
                    fun loadOnce() {
                        if (loaded) return
                        loaded = true
                        if (control.state == AccountNetworkState.Normal) {
                            loadHome(view)
                        }
                        refresh()
                    }
                    clearProxy { loadOnce() }
                    // Never hang on the callback: direct mode is the
                    // owner's chosen route, load after a short grace.
                    mainHandler.postDelayed({ loadOnce() }, 1500)
                }
            }
            AccountNetworkState.ProxyApplying -> applyProxy { ok, reason ->
                if (ok) {
                    control.onProxyApplied()
                } else {
                    // Bounded auto-reconnect to the configured endpoint.
                    scheduleReconnect(control.onProxyFailed(reason))
                }
                if (control.mayLoadPage) loadHome(view) else holdPage(view)
                refresh()
            }
            else -> {
                // Off / tunnel-not-configured / emergency / failed /
                // reconnecting: hold the page, fail closed. A held
                // account's forwarder stops; other accounts untouched.
                if (control.state !is AccountNetworkState.Reconnecting) {
                    stopForwarder(
                        emergency = control.state ==
                            AccountNetworkState.EmergencyDisconnected
                    )
                }
                holdPage(view)
                refresh()
            }
        }
    }

    private fun loadHome(view: WebView) {
        pageError = null
        pageLoading = true
        val current = view.url
        if (pageLoaded && current != null && current != "about:blank") {
            view.reload()
        } else {
            view.loadUrl(MUSE_HOME)
        }
        pageLoaded = true
        refreshUi()
    }

    private fun holdPage(view: WebView) {
        view.stopLoading()
        if (pageLoaded) {
            view.loadUrl("about:blank")
            pageLoaded = false
        }
    }

    /**
     * Start this account's loopback forwarder (lane port 18081-18084)
     * and point this process's WebView proxy override at it.
     * LOCAL_PROXY: forwarder dials directly (exit IP = this device,
     * not a VPN). UPSTREAM_PROXY: forwarder chains to the owner's
     * approved upstream only. Bind failure fails closed.
     */
    private fun applyProxy(done: (Boolean, String) -> Unit) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            done(false, "perangkat tidak mendukung VPN per akun")
            return
        }
        val upstream = when (control.mode) {
            AccountNetworkMode.LOCAL_PROXY -> null
            AccountNetworkMode.PROXY -> proxyConfig ?: run {
                done(false, "VPN belum siap untuk akun ini")
                return
            }
            else -> {
                done(false, "mode tidak memakai VPN")
                return
            }
        }
        try {
            LoopbackProxyRegistry.ensureStarted(
                accountId = account.id,
                lane = lane,
                upstream = upstream,
            )
        } catch (e: Exception) {
            done(
                false,
                "VPN akun ini gagal mulai: ${e.message}",
            )
            return
        }
        // Supervisor foreground service keeps this account's forwarder
        // alive with a notification after the screen/APK is left.
        NetworkSupervisorService.start(
            context = this,
            accountId = account.id,
            displayName = account.displayName,
            lane = lane,
            upstream = upstream?.redacted(),
            autoReconnect = control.autoReconnect,
        )
        val rule = "http://127.0.0.1:${AccountLanes.portForLane(lane)}"

        val webKitConfig = WebKitProxyConfig.Builder()
            .addProxyRule(rule)
            .addDirect()
            .build()
        ProxyController.getInstance().setProxyOverride(
            webKitConfig,
            callbackExecutor,
            Runnable {
                runOnUiThread {
                    proxyOverrideActive = true
                    done(true, "")
                }
            },
        )
    }

    /** Stop only this account's forwarder + supervisor entry. */
    private fun stopForwarder(emergency: Boolean) {
        LoopbackProxyRegistry.stop(account.id)
        NetworkSupervisorService.stop(this, account.id, emergency)
    }

    private fun clearProxy(done: () -> Unit) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            done()
            return
        }
        ProxyController.getInstance().clearProxyOverride(
            callbackExecutor,
            Runnable {
                runOnUiThread {
                    proxyOverrideActive = false
                    done()
                }
            },
        )
    }

    @Composable
    private fun BrowserScreen(initialMode: AccountNetworkMode) {
        var tick by remember { mutableIntStateOf(0) }
        val refresh: () -> Unit = { tick++ }
        refreshUi = refresh

        // Apply the initial mode once the screen (and its WebView) is
        // attached, so the first loadUrl paints instead of going to a
        // detached view.
        LaunchedEffect(Unit) {
            if (initialMode != AccountNetworkMode.NORMAL) {
                control.selectMode(initialMode)
            }
            syncNetwork(refresh)
        }

        BackHandler {
            val view = webView
            if (control.mayLoadPage && view != null && view.canGoBack()) {
                view.goBack()
            } else {
                finish()
            }
        }

        // Read tick so async state changes recompose this screen.
        @Suppress("UNUSED_EXPRESSION") tick

        Column(modifier = Modifier.fillMaxSize()) {
            // Thin dark bar: home, account chip + quota, refresh, menu.
            var accountMenu by remember { androidx.compose.runtime.mutableStateOf(false) }
            var moreMenu by remember { androidx.compose.runtime.mutableStateOf(false) }
            val quotaPct = QuotaStore(this@AccountBrowserActivity)
                .load(account.id)?.weeklyRemainingPercent
            Row(
                modifier = Modifier.fillMaxWidth().background(Ink)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(38.dp).clickable { finish() },
                    contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(21.dp)) {
                        val stroke = size.minDimension * 0.11f
                        val roof = Path().apply {
                            moveTo(size.width * 0.08f, size.height * 0.48f)
                            lineTo(size.width * 0.50f, size.height * 0.10f)
                            lineTo(size.width * 0.92f, size.height * 0.48f)
                        }
                        drawPath(roof, Amber, style = Stroke(stroke, cap = StrokeCap.Round))
                        drawLine(Amber, Offset(size.width * 0.22f, size.height * 0.42f),
                            Offset(size.width * 0.22f, size.height * 0.90f), stroke, StrokeCap.Round)
                        drawLine(Amber, Offset(size.width * 0.78f, size.height * 0.42f),
                            Offset(size.width * 0.78f, size.height * 0.90f), stroke, StrokeCap.Round)
                        drawLine(Amber, Offset(size.width * 0.22f, size.height * 0.90f),
                            Offset(size.width * 0.78f, size.height * 0.90f), stroke, StrokeCap.Round)
                    }
                }
                Box(Modifier.weight(1f)) {
                    Row(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFF24304A))
                            .clickable { accountMenu = true }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(account.displayName, color = Color.White,
                            fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            maxLines = 1)
                        if (quotaPct != null) {
                            Spacer(Modifier.width(8.dp))
                            Text("$quotaPct%", color = Amber, fontSize = 13.sp,
                                fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("▾", color = Color.White, fontSize = 13.sp)
                    }
                    DropdownMenu(expanded = accountMenu,
                        onDismissRequest = { accountMenu = false }) {
                        val others = AccountStore(this@AccountBrowserActivity)
                            .load().filter { it.id != account.id }
                        if (others.isEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Tidak ada akun lain") },
                                onClick = { accountMenu = false })
                        }
                        others.forEach { other ->
                            DropdownMenuItem(
                                text = { Text(other.displayName) },
                                onClick = {
                                    accountMenu = false
                                    startActivity(openIntent(
                                        this@AccountBrowserActivity, other, null,
                                        null, confirmEmergency))
                                    finish()
                                })
                        }
                    }
                }
                Box(Modifier.size(38.dp).clickable {
                    if (control.mayLoadPage) webView?.reload()
                }, contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(20.dp)) {
                        val stroke = size.minDimension * 0.11f
                        drawArc(Color.White, -60f, 300f, false,
                            topLeft = Offset(size.width * 0.14f, size.height * 0.14f),
                            size = androidx.compose.ui.geometry.Size(
                                size.width * 0.72f, size.height * 0.72f),
                            style = Stroke(stroke, cap = StrokeCap.Round))
                        val head = Path().apply {
                            moveTo(size.width * 0.86f, size.height * 0.06f)
                            lineTo(size.width * 0.88f, size.height * 0.34f)
                            lineTo(size.width * 0.60f, size.height * 0.26f)
                            close()
                        }
                        drawPath(head, Color.White)
                    }
                }
                Box {
                    Box(Modifier.size(38.dp).clickable { moreMenu = true },
                        contentAlignment = Alignment.Center) {
                        Text("⋮", color = Color.White, fontSize = 20.sp,
                            fontWeight = FontWeight.Bold)
                    }
                    DropdownMenu(expanded = moreMenu,
                        onDismissRequest = { moreMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Beranda Muse") },
                            onClick = {
                                moreMenu = false
                                if (control.mayLoadPage) webView?.loadUrl(MUSE_HOME)
                            })
                        DropdownMenuItem(
                            text = { Text("Reset sesi akun ini") },
                            onClick = {
                                moreMenu = false
                                ProfileGate.deleteProfile(account)
                                if (control.mayLoadPage) webView?.loadUrl(MUSE_HOME)
                            })
                        DropdownMenuItem(
                            text = { Text("Tutup") },
                            onClick = { moreMenu = false; finish() })
                    }
                }
            }

            when {
                !profileAttached -> BlockedMessage(
                    "Isolasi profil tidak bisa dipastikan di perangkat ini, jadi akun " +
                        "tidak dibuka. Perbarui Android System WebView, lalu coba lagi."
                )
                control.mayLoadPage -> Box(Modifier.fillMaxSize()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ensureWebView() },
                    )
                    if (pageLoading) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth()
                                .align(Alignment.TopCenter),
                            color = Amber,
                        )
                    }
                    pageError?.let { message ->
                        Column(
                            modifier = Modifier.fillMaxSize()
                                .background(Bg).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(message, color = Paper)
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = {
                                    pageError = null
                                    syncNetwork(refresh)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Amber, contentColor = Ink),
                            ) { Text("Coba lagi") }
                        }
                    }
                }
                else -> Column(
                    modifier = Modifier.fillMaxSize().background(Bg).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("Akun ini sedang ditahan.", color = Paper)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            if (control.state ==
                                AccountNetworkState.EmergencyDisconnected
                            ) control.rearm() else control.switchOn()
                            syncNetwork(refresh)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Ink),
                    ) { Text("Aktifkan lagi") }
                }
            }
        }
    }

    @Composable
    private fun BlockedMessage(text: String) {
        Box(
            modifier = Modifier.fillMaxSize().background(Bg).padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, color = Paper)
        }
    }

    companion object {
        private const val EXTRA_ACCOUNT_ID = "account_id"
        private const val EXTRA_DISPLAY_NAME = "display_name"
        private const val EXTRA_TASK_LABEL = "task_label"
        private const val EXTRA_DELETE_PROFILE = "delete_profile"
        private const val EXTRA_INITIAL_MODE = "initial_mode"
        private const val EXTRA_PROXY_TYPE = "proxy_type"
        private const val EXTRA_PROXY_HOST = "proxy_host"
        private const val EXTRA_PROXY_PORT = "proxy_port"
        private const val EXTRA_PROXY_USERNAME = "proxy_username"
        private const val EXTRA_PROXY_REGION = "proxy_region"
        private const val EXTRA_LANE = "lane"
        private const val EXTRA_CARD_MODE = "card_mode"
        private const val EXTRA_CARD_ON = "card_on"
        private const val EXTRA_CARD_AUTO_RECONNECT = "card_auto_reconnect"
        private const val EXTRA_CARD_EMERGENCY = "card_emergency"
        private const val EXTRA_CARD_UPDATED_AT = "card_updated_at"
        private const val EXTRA_CONFIRM_EMERGENCY = "confirm_emergency"
        const val ACTION_CLOSE_SESSION = "id.vamos.agent.CLOSE_SESSION"

        private fun slotClass(accountId: String): Class<*> =
            if (BrowserSlots.slotFor(accountId) == 0) {
                AccountBrowserActivityA::class.java
            } else {
                AccountBrowserActivityB::class.java
            }

        /**
         * Open [account] in its pinned browser process. Only the redacted
         * proxy config crosses the intent — never a password.
         */
        fun openIntent(
            context: Context,
            account: MuseAccount,
            proxyConfig: ProxyConfig?,
            cardSettings: AccountNetworkSettings? = null,
            confirmEmergency: Boolean = true,
        ): Intent = Intent(context, slotClass(account.id)).apply {
            putExtra(EXTRA_CONFIRM_EMERGENCY, confirmEmergency)
            putExtra(EXTRA_ACCOUNT_ID, account.id)
            putExtra(EXTRA_DISPLAY_NAME, account.displayName)
            putExtra(EXTRA_TASK_LABEL, account.taskLabel)
            putExtra(
                EXTRA_INITIAL_MODE,
                if (proxyConfig != null) {
                    AccountNetworkMode.PROXY.name
                } else {
                    AccountNetworkMode.NORMAL.name
                },
            )
            if (cardSettings != null) {
                putExtra(EXTRA_LANE, cardSettings.lane)
                putExtra(EXTRA_CARD_MODE, cardSettings.mode.name)
                putExtra(EXTRA_CARD_ON, cardSettings.networkOn)
                putExtra(EXTRA_CARD_AUTO_RECONNECT, cardSettings.autoReconnect)
                putExtra(EXTRA_CARD_EMERGENCY, cardSettings.emergencyDisconnected)
                putExtra(EXTRA_CARD_UPDATED_AT, cardSettings.updatedAtMillis)
            }
            if (proxyConfig != null) {
                putExtra(EXTRA_PROXY_TYPE, proxyConfig.type.name)
                putExtra(EXTRA_PROXY_HOST, proxyConfig.host)
                putExtra(EXTRA_PROXY_PORT, proxyConfig.port)
                putExtra(EXTRA_PROXY_USERNAME, proxyConfig.username)
                putExtra(EXTRA_PROXY_REGION, proxyConfig.regionLabel)
            }
        }

        /**
         * Ask this account's browser screen (if open) to close. The
         * saved login session/profile is not touched.
         */
        fun closeSession(context: Context, account: MuseAccount) {
            context.sendBroadcast(
                Intent(ACTION_CLOSE_SESSION)
                    .setPackage(context.packageName)
                    .putExtra(EXTRA_ACCOUNT_ID, account.id)
            )
        }

        /** Delete the account's profile inside its own browser process. */
        fun deleteProfileIntent(context: Context, account: MuseAccount): Intent =
            Intent(context, slotClass(account.id)).apply {
                putExtra(EXTRA_ACCOUNT_ID, account.id)
                putExtra(EXTRA_DISPLAY_NAME, account.displayName)
                putExtra(EXTRA_DELETE_PROFILE, true)
            }

        private fun readCardSettings(
            intent: Intent,
            accountId: String,
        ): AccountNetworkSettings? {
            val modeName = intent.getStringExtra(EXTRA_CARD_MODE) ?: return null
            val mode = runCatching { AccountNetworkMode.valueOf(modeName) }
                .getOrNull() ?: return null
            return AccountNetworkSettings(
                accountId = accountId,
                mode = mode,
                networkOn = intent.getBooleanExtra(EXTRA_CARD_ON, true),
                autoReconnect =
                    intent.getBooleanExtra(EXTRA_CARD_AUTO_RECONNECT, true),
                emergencyDisconnected =
                    intent.getBooleanExtra(EXTRA_CARD_EMERGENCY, false),
                updatedAtMillis =
                    intent.getLongExtra(EXTRA_CARD_UPDATED_AT, 0L),
                lane = intent.getIntExtra(EXTRA_LANE, -1),
            ).takeIf { it.validate().isEmpty() }
        }

        private fun readProxyConfig(intent: Intent, accountId: String): ProxyConfig? {
            val host = intent.getStringExtra(EXTRA_PROXY_HOST) ?: return null
            val type = runCatching {
                ProxyType.valueOf(intent.getStringExtra(EXTRA_PROXY_TYPE) ?: "HTTP")
            }.getOrDefault(ProxyType.HTTP)
            val config = ProxyConfig(
                accountId = accountId,
                type = type,
                host = host,
                port = intent.getIntExtra(EXTRA_PROXY_PORT, type.defaultPort),
                username = intent.getStringExtra(EXTRA_PROXY_USERNAME) ?: "",
                regionLabel = intent.getStringExtra(EXTRA_PROXY_REGION) ?: "",
                password = null,
            )
            return config.takeIf { it.validate().isEmpty() }
        }
    }
}
