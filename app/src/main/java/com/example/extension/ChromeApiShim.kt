package com.example.extension

import org.json.JSONArray
import org.json.JSONObject

/**
 * Generates JavaScript code for:
 * 1. True document-start Desktop Chrome spoofing on Chrome Web Store (so the store treats Android as desktop Windows Chrome).
 * 2. Direct Web Store "Chrome'a Ekle" / "Add to Chrome" button bridge (NEVER a separate download form).
 * 3. Comprehensive `window.chrome` & `browser` API runtime shim backed by Kotlin @JavascriptInterface.
 */
object ChromeApiShim {

    /**
     * Injected at document-start into Chrome Web Store (and optional desktop-spoofed tabs).
     * Makes Chrome Web Store believe the device is Windows 10 Desktop Google Chrome 131,
     * and wires the Web Store's own "Chrome'a Ekle" / "Add to Chrome" button directly to our CRX installer.
     */
    fun buildWebStoreSpoofAndBridgeScript(installedIdsJson: String): String {
        return """
(function() {
  if (window.__novaDesktopSpoofApplied) {
    try {
      var updated = $installedIdsJson;
      if (Array.isArray(updated) && window.__novaInstalledExtIds) {
        updated.forEach(function(id) { window.__novaInstalledExtIds.add(id); });
      }
    } catch (e) {}
    return;
  }
  window.__novaDesktopSpoofApplied = true;

  var isWebStore = /chromewebstore\.google\.com|chrome\.google\.com/i.test(location.hostname);
  var desktopUA = "${CrxExtractor.DESKTOP_CHROME_UA}";

  function defineGetter(obj, prop, value) {
    try {
      Object.defineProperty(obj, prop, {
        get: function() { return value; },
        configurable: true
      });
    } catch (e) {}
  }

  // Spoof desktop Chrome identity signals WITHOUT breaking real screen dimensions or touch input
  // (Real touchscreen Windows Chrome laptops have touch points and narrower split-screen windows)
  defineGetter(navigator, 'userAgent', desktopUA);
  defineGetter(navigator, 'appVersion', "5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
  defineGetter(navigator, 'platform', 'Win32');
  defineGetter(navigator, 'vendor', 'Google Inc.');

  var desktopBrands = [
    { brand: "Google Chrome", version: "131" },
    { brand: "Chromium", version: "131" },
    { brand: "Not_A Brand", version: "24" }
  ];
  var fullBrands = [
    { brand: "Google Chrome", version: "${CrxExtractor.DESKTOP_CHROME_VERSION}" },
    { brand: "Chromium", version: "${CrxExtractor.DESKTOP_CHROME_VERSION}" },
    { brand: "Not_A Brand", version: "24.0.0.0" }
  ];
  defineGetter(navigator, 'userAgentData', {
    brands: desktopBrands,
    mobile: false,
    platform: "Windows",
    getHighEntropyValues: function(hints) {
      return Promise.resolve({
        architecture: "x86",
        bitness: "64",
        brands: desktopBrands,
        fullVersionList: fullBrands,
        mobile: false,
        model: "",
        platform: "Windows",
        platformVersion: "15.0.0",
        uaFullVersion: "${CrxExtractor.DESKTOP_CHROME_VERSION}",
        wow64: false
      });
    },
    toJSON: function() {
      return { brands: desktopBrands, mobile: false, platform: "Windows" };
    }
  });

  if (isWebStore) {
    window.__novaInstalledExtIds = new Set($installedIdsJson);

    // Expose desktop chrome.* API stubs expected by Chrome Web Store
    if (!window.chrome) window.chrome = {};
    window.chrome.app = window.chrome.app || {
      isInstalled: false,
      InstallState: { DISABLED: "disabled", INSTALLED: "installed", NOT_INSTALLED: "not_installed" }
    };
    window.chrome.csi = window.chrome.csi || function() { return {}; };
    window.chrome.loadTimes = window.chrome.loadTimes || function() { return {}; };
    window.chrome.runtime = window.chrome.runtime || {
      id: undefined,
      connect: function() {
        return {
          onMessage: { addListener: function() {} },
          onDisconnect: { addListener: function() {} },
          postMessage: function() {}
        };
      },
      sendMessage: function() {}
    };

    window.chrome.webstorePrivate = window.chrome.webstorePrivate || {
      getExtensionStatus: function(id, manifest, cb) {
        if (typeof manifest === 'function') cb = manifest;
        var status = window.__novaInstalledExtIds.has(id) ? "enabled" : "installable";
        if (typeof cb === 'function') setTimeout(function() { cb(status); }, 0);
      },
      getBrowserLogin: function(cb) { if (cb) cb(""); },
      getStoreLogin: function(cb) { if (cb) cb(""); },
      getIsLauncherEnabled: function(cb) { if (cb) cb(false); },
      isInIncognitoMode: function(cb) { if (cb) cb(false); },
      getFullChromeVersion: function(cb) { if (cb) cb({ version_number: "${CrxExtractor.DESKTOP_CHROME_VERSION}" }); },
      beginInstallWithManifest3: function(details, cb) {
        try {
          var extId = (details && details.id) || extractCurrentExtId();
          var title = (details && details.localizedName) || getPageTitle();
          if (extId && window.NovaStoreBridge) {
            window.NovaStoreBridge.installFromWebStore(extId, title, "");
          }
        } catch (e) {}
        if (typeof cb === 'function') setTimeout(function() { cb(""); }, 50);
      },
      completeInstall: function(id, cb) {
        if (typeof cb === 'function') setTimeout(function() { cb(); }, 50);
      }
    };

    function extractCurrentExtId() {
      var m = location.pathname.match(/\/([a-p]{32})(?:[\/?#]|$)/);
      if (m) return m[1];
      m = location.href.match(/\/([a-p]{32})(?:[\/?#]|$)/);
      return m ? m[1] : null;
    }

    function getPageTitle() {
      var h1 = document.querySelector('main h1, h1');
      if (h1 && h1.innerText && h1.innerText.trim().length > 0) {
        return h1.innerText.trim();
      }
      return document.title.replace(/\s*[-–]\s*(Chrome Web Mağazası|Chrome Web Store).*$/i, '').trim();
    }

    // Never interfere with header, nav, search, dialogs, or input controls
    function isInsideChromeUiChrome(el) {
      if (!el || !el.closest) return false;
      return !!el.closest('header, nav, [role="banner"], [role="search"], [role="navigation"], [role="listbox"], form');
    }

    function isInstallButtonText(txt) {
      if (!txt) return false;
      var t = txt.trim().toLowerCase().replace(/\s+/g, ' ');
      if (t.length === 0 || t.length > 48) return false;
      if (t.indexOf("ara") === 0 || t.indexOf("search") === 0 || t.indexOf("menü") === 0 || t.indexOf("menu") === 0) {
        return false;
      }
      return t === "chrome'a ekle" ||
        t === "add to chrome" ||
        t === "chrome’a ekle" ||
        t === "chrome'a ekleniyor..." ||
        t === "uzantıyı ekle" ||
        t === "chrome'dan kaldır" ||
        t === "chrome’dan kaldır" ||
        t === "remove from chrome" ||
        t === "chrome'dan kaldır (kurulu)" ||
        t === "masaüstü chrome'a geçin" ||
        t === "switch to chrome" ||
        t === "chrome'u edinin" ||
        t === "get chrome" ||
        t === "chrome'da kullanılabilir" ||
        t === "chrome’da kullanılabilir" ||
        t === "available on chrome";
    }

    function isRemoveButtonText(txt) {
      var t = (txt || '').trim().toLowerCase();
      return t.indexOf("kaldır") !== -1 || t.indexOf("remove from chrome") !== -1;
    }

    function isSwitchBannerText(txt) {
      var t = (txt || '').trim().toLowerCase();
      return t === "masaüstü chrome'a geçin" ||
        t === "switch to chrome" ||
        t === "get chrome" ||
        t === "chrome'u edinin" ||
        t === "available on chrome" ||
        t === "chrome'da kullanılabilir" ||
        t === "chrome’da kullanılabilir";
    }

    // Intercept clicks ONLY on the actual extension detail page install button
    document.addEventListener('click', function(ev) {
      var extId = extractCurrentExtId();
      if (!extId) return;
      var target = ev.target;
      if (!target || isInsideChromeUiChrome(target)) return;

      var btn = target.closest ? target.closest('button, [role="button"], a[role="button"]') : target;
      if (!btn || isInsideChromeUiChrome(btn)) return;

      var label = (btn.innerText || btn.textContent || btn.getAttribute('aria-label') || '').trim();
      var isMarkedNova = btn.getAttribute('data-nova-ext-btn') === 'true';

      if (isMarkedNova || isInstallButtonText(label)) {
        ev.preventDefault();
        ev.stopPropagation();
        ev.stopImmediatePropagation();

        if (isRemoveButtonText(label)) {
          if (window.NovaStoreBridge) {
            window.NovaStoreBridge.openExtensionsOrUninstall(extId, getPageTitle());
          }
          return;
        }

        if (btn.getAttribute('data-nova-installing') === 'true') {
          return;
        }

        btn.setAttribute('data-nova-ext-btn', 'true');
        btn.setAttribute('data-nova-installing', 'true');
        updateButtonVisual(btn, "İndiriliyor...", false, true);
        if (window.NovaStoreBridge) {
          window.NovaStoreBridge.installFromWebStore(extId, getPageTitle(), "");
        }
      }
    }, true);

    function updateButtonVisual(btn, newText, isInstalled, isLoading) {
      var span = btn.querySelector('span[jsname], span') || btn;
      if (span && span.children.length === 0) {
        span.textContent = newText;
      } else {
        var walker = document.createTreeWalker(btn, NodeFilter.SHOW_TEXT);
        var node;
        while ((node = walker.nextNode())) {
          if (node.nodeValue && node.nodeValue.trim().length > 0) {
            node.nodeValue = newText;
            break;
          }
        }
      }
      btn.disabled = false;
      btn.removeAttribute('disabled');
      btn.setAttribute('aria-disabled', 'false');
      btn.style.pointerEvents = 'auto';
      btn.style.opacity = isLoading ? '0.8' : '1';
      if (isInstalled) {
        btn.style.backgroundColor = '#059669';
        btn.style.color = '#FFFFFF';
      } else {
        btn.style.backgroundColor = '';
        btn.style.color = '';
      }
    }

    // Only scans extension detail pages (main content only) — never touches header/search!
    function scanAndEnableStoreButtons() {
      var extId = extractCurrentExtId();
      if (!extId) return;
      var installed = window.__novaInstalledExtIds.has(extId);

      var root = document.querySelector('main') || document.body;
      if (!root) return;

      var buttons = root.querySelectorAll('button, [role="button"]');
      for (var j = 0; j < buttons.length; j++) {
        var btn = buttons[j];
        if (isInsideChromeUiChrome(btn)) continue;
        var txt = (btn.innerText || btn.textContent || btn.getAttribute('aria-label') || '').trim();
        if (!txt || txt.length > 48) continue;

        if (isInstallButtonText(txt) || btn.getAttribute('data-nova-ext-btn') === 'true') {
          btn.setAttribute('data-nova-ext-btn', 'true');
          btn.disabled = false;
          btn.removeAttribute('disabled');
          btn.setAttribute('aria-disabled', 'false');
          btn.style.pointerEvents = 'auto';
          btn.style.cursor = 'pointer';

          if (btn.getAttribute('data-nova-installing') === 'true') continue;

          if (installed && !isRemoveButtonText(txt)) {
            updateButtonVisual(btn, "Chrome'dan kaldır (Kurulu)", true, false);
          } else if (!installed && isSwitchBannerText(txt)) {
            updateButtonVisual(btn, "Chrome'a ekle", false, false);
          }
        }
      }
    }

    window.__novaOnExtensionInstallState = function(extId, state, msg) {
      if (state === 'installed') {
        window.__novaInstalledExtIds.add(extId);
      } else if (state === 'removed') {
        window.__novaInstalledExtIds.delete(extId);
      }
      var curId = extractCurrentExtId();
      if (curId !== extId) return;
      var btns = document.querySelectorAll('[data-nova-ext-btn="true"]');
      for (var i = 0; i < btns.length; i++) {
        var b = btns[i];
        b.removeAttribute('data-nova-installing');
        if (state === 'installed') {
          updateButtonVisual(b, "Chrome'dan kaldır (Kurulu)", true, false);
        } else if (state === 'failed' || state === 'removed' || state === 'cancelled') {
          updateButtonVisual(b, "Chrome'a ekle", false, false);
        } else if (state === 'downloading') {
          b.setAttribute('data-nova-installing', 'true');
          updateButtonVisual(b, msg || "İndiriliyor...", false, true);
        }
      }
    };

    var scanTimer = null;
    function scheduleScan() {
      if (!extractCurrentExtId()) return;
      if (scanTimer) clearTimeout(scanTimer);
      scanTimer = setTimeout(scanAndEnableStoreButtons, 500);
    }

    if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', scheduleScan);
    } else {
      scheduleScan();
    }

    try {
      // Only watch childList (NO attributes: true!) so opening/focusing search never triggers layout thrashing
      var obs = new MutationObserver(scheduleScan);
      obs.observe(document.body || document.documentElement, { childList: true, subtree: true });
    } catch (e) {}
  }
})();
        """.trimIndent()
    }

    /**
     * Builds the full `chrome` / `browser` extension API shim for a specific extension ID.
     * Used inside:
     *   - Extension popup.html
     *   - Extension options.html
     *   - Extension background service worker / scripts host
     *   - Content scripts injected onto visited websites (scoped closure)
     */
    fun buildExtensionChromeApiScript(
        extension: InstalledExtension,
        manifestJson: String,
        initialLocalStorageJson: String,
        initialSyncStorageJson: String,
        localeMessagesJson: String,
        contextType: String // "popup", "options", "background", "content"
    ): String {
        val safeManifest = manifestJson.ifBlank { "{}" }
        val safeLocal = initialLocalStorageJson.ifBlank { "{}" }
        val safeSync = initialSyncStorageJson.ifBlank { "{}" }
        val safeMsgs = localeMessagesJson.ifBlank { "{}" }
        val extOrigin = extension.virtualOrigin
        val extId = JSONObject.quote(extension.id)

        return """
(function(global) {
  var EXT_ID = $extId;
  var EXT_ORIGIN = "$extOrigin";
  var CONTEXT_TYPE = "$contextType";
  var MANIFEST = $safeManifest;
  var LOCALES = $safeMsgs;
  var LOCAL_STORE = $safeLocal;
  var SYNC_STORE = $safeSync;

  function makeEvent() {
    var listeners = [];
    return {
      addListener: function(fn) { if (typeof fn === 'function' && listeners.indexOf(fn) === -1) listeners.push(fn); },
      removeListener: function(fn) { var idx = listeners.indexOf(fn); if (idx !== -1) listeners.splice(idx, 1); },
      hasListener: function(fn) { return listeners.indexOf(fn) !== -1; },
      hasListeners: function() { return listeners.length > 0; },
      _dispatch: function() {
        var args = arguments;
        var results = [];
        listeners.slice().forEach(function(fn) {
          try { results.push(fn.apply(null, args)); } catch (e) { console.warn('[NovaExt listener]', EXT_ID, e); }
        });
        return results;
      }
    };
  }

  function makeStorageArea(areaName, backing) {
    function pickKeys(keys) {
      var res = {};
      if (keys === null || keys === undefined) {
        Object.keys(backing).forEach(function(k) { res[k] = backing[k]; });
      } else if (typeof keys === 'string') {
        if (Object.prototype.hasOwnProperty.call(backing, keys)) res[keys] = backing[keys];
      } else if (Array.isArray(keys)) {
        keys.forEach(function(k) {
          if (Object.prototype.hasOwnProperty.call(backing, k)) res[k] = backing[k];
        });
      } else if (typeof keys === 'object') {
        Object.keys(keys).forEach(function(k) {
          res[k] = Object.prototype.hasOwnProperty.call(backing, k) ? backing[k] : keys[k];
        });
      }
      return res;
    }

    function persist() {
      try {
        if (window.NovaExtBridge) {
          window.NovaExtBridge.saveStorage(EXT_ID, areaName, JSON.stringify(backing));
        }
      } catch (e) {}
    }

    var area = {
      get: function(keys, cb) {
        var result = pickKeys(keys);
        var p = Promise.resolve(result);
        if (typeof cb === 'function') setTimeout(function() { cb(result); }, 0);
        return p;
      },
      set: function(items, cb) {
        var changes = {};
        if (items && typeof items === 'object') {
          Object.keys(items).forEach(function(k) {
            changes[k] = { oldValue: backing[k], newValue: items[k] };
            backing[k] = items[k];
          });
          persist();
          try { storageObj.onChanged._dispatch(changes, areaName); } catch (e) {}
        }
        var p = Promise.resolve();
        if (typeof cb === 'function') setTimeout(function() { cb(); }, 0);
        return p;
      },
      remove: function(keys, cb) {
        var arr = Array.isArray(keys) ? keys : [keys];
        var changes = {};
        arr.forEach(function(k) {
          if (Object.prototype.hasOwnProperty.call(backing, k)) {
            changes[k] = { oldValue: backing[k] };
            delete backing[k];
          }
        });
        persist();
        if (Object.keys(changes).length > 0) {
          try { storageObj.onChanged._dispatch(changes, areaName); } catch (e) {}
        }
        var p = Promise.resolve();
        if (typeof cb === 'function') setTimeout(function() { cb(); }, 0);
        return p;
      },
      clear: function(cb) {
        var changes = {};
        Object.keys(backing).forEach(function(k) {
          changes[k] = { oldValue: backing[k] };
          delete backing[k];
        });
        persist();
        try { storageObj.onChanged._dispatch(changes, areaName); } catch (e) {}
        var p = Promise.resolve();
        if (typeof cb === 'function') setTimeout(function() { cb(); }, 0);
        return p;
      },
      getBytesInUse: function(keys, cb) {
        var size = JSON.stringify(pickKeys(keys)).length;
        if (typeof cb === 'function') setTimeout(function() { cb(size); }, 0);
        return Promise.resolve(size);
      }
    };
    return area;
  }

  var onChangedEvent = makeEvent();
  var storageObj = {
    onChanged: onChangedEvent,
    local: null,
    sync: null,
    session: null,
    managed: null
  };
  storageObj.local = makeStorageArea('local', LOCAL_STORE);
  storageObj.sync = makeStorageArea('sync', SYNC_STORE);
  storageObj.session = makeStorageArea('session', {});
  storageObj.managed = storageObj.local;

  var onMessageEvent = makeEvent();
  var onInstalledEvent = makeEvent();
  var onStartupEvent = makeEvent();
  var onConnectEvent = makeEvent();

  var pendingCallbacks = {};
  var cbCounter = 1;

  global.__novaExtDispatchMessage = global.__novaExtDispatchMessage || {};
  global.__novaExtDispatchMessage[EXT_ID] = function(rawPayload, senderJson, replyId) {
    var payload = rawPayload;
    try { payload = JSON.parse(rawPayload); } catch (e) {}
    var sender = { id: EXT_ID };
    try { sender = JSON.parse(senderJson); } catch (e) {}
    var responded = false;
    function sendResponse(resp) {
      if (responded) return;
      responded = true;
      if (replyId && window.NovaExtBridge) {
        try { window.NovaExtBridge.deliverMessageReply(replyId, JSON.stringify(resp === undefined ? null : resp)); } catch (e) {}
      }
    }
    var rets = onMessageEvent._dispatch(payload, sender, sendResponse);
    var asyncKeep = rets.some(function(r) { return r === true; });
    if (!asyncKeep && !responded && replyId) {
      sendResponse(undefined);
    }
  };

  global.__novaExtReceiveReply = global.__novaExtReceiveReply || function(replyId, respJson) {
    var cb = pendingCallbacks[replyId];
    if (!cb) return;
    delete pendingCallbacks[replyId];
    var data = undefined;
    try { data = JSON.parse(respJson); } catch (e) {}
    cb(data);
  };

  global.__novaExtSyncStorage = global.__novaExtSyncStorage || {};
  global.__novaExtSyncStorage[EXT_ID] = function(areaName, newJson) {
    try {
      var parsed = JSON.parse(newJson);
      var target = areaName === 'sync' ? SYNC_STORE : LOCAL_STORE;
      var changes = {};
      Object.keys(target).forEach(function(k) {
        if (!(k in parsed)) { changes[k] = { oldValue: target[k] }; delete target[k]; }
      });
      Object.keys(parsed).forEach(function(k) {
        if (JSON.stringify(target[k]) !== JSON.stringify(parsed[k])) {
          changes[k] = { oldValue: target[k], newValue: parsed[k] };
          target[k] = parsed[k];
        }
      });
      if (Object.keys(changes).length > 0) {
        onChangedEvent._dispatch(changes, areaName);
      }
    } catch (e) {}
  };

  function getTabListSync() {
    try {
      if (window.NovaExtBridge) {
        return JSON.parse(window.NovaExtBridge.getTabsJson() || "[]");
      }
    } catch (e) {}
    return [{ id: 1, index: 0, active: true, highlighted: true, url: location.href, title: document.title, status: "complete" }];
  }

  var runtimeObj = {
    id: EXT_ID,
    lastError: undefined,
    getURL: function(path) {
      var p = (path || "").toString().replace(/^\/+/, "");
      return EXT_ORIGIN + "/" + p;
    },
    getManifest: function() { return MANIFEST; },
    sendMessage: function(extIdOrMsg, msgOrOpt, optOrCb, maybeCb) {
      var msg = (typeof extIdOrMsg === 'string') ? msgOrOpt : extIdOrMsg;
      var cb = typeof maybeCb === 'function' ? maybeCb :
               typeof optOrCb === 'function' ? optOrCb :
               typeof msgOrOpt === 'function' ? msgOrOpt : null;
      var replyId = EXT_ID + "_" + (cbCounter++);
      var prom = new Promise(function(resolve) {
        pendingCallbacks[replyId] = function(res) {
          if (cb) try { cb(res); } catch (e) {}
          resolve(res);
        };
      });
      try {
        if (window.NovaExtBridge) {
          window.NovaExtBridge.sendRuntimeMessage(EXT_ID, CONTEXT_TYPE, JSON.stringify(msg === undefined ? null : msg), replyId);
        }
      } catch (e) {}
      setTimeout(function() {
        if (pendingCallbacks[replyId]) {
          pendingCallbacks[replyId](undefined);
        }
      }, 2500);
      return prom;
    },
    connect: function() {
      return {
        name: "",
        postMessage: function(m) { runtimeObj.sendMessage(m); },
        disconnect: function() {},
        onMessage: makeEvent(),
        onDisconnect: makeEvent()
      };
    },
    openOptionsPage: function(cb) {
      try { if (window.NovaExtBridge) window.NovaExtBridge.openOptionsPage(EXT_ID); } catch (e) {}
      if (cb) cb();
      return Promise.resolve();
    },
    getPlatformInfo: function(cb) {
      var info = { os: "win", arch: "x86-64", nacl_arch: "x86-64" };
      if (cb) setTimeout(function() { cb(info); }, 0);
      return Promise.resolve(info);
    },
    onMessage: onMessageEvent,
    onInstalled: onInstalledEvent,
    onStartup: onStartupEvent,
    onConnect: onConnectEvent
  };

  var tabsObj = {
    query: function(queryInfo, cb) {
      var tabs = getTabListSync();
      if (queryInfo && typeof queryInfo === 'object') {
        if (queryInfo.active === true) tabs = tabs.filter(function(t) { return t.active; });
        if (queryInfo.currentWindow === true) tabs = tabs.filter(function(t) { return true; });
      }
      if (typeof cb === 'function') setTimeout(function() { cb(tabs); }, 0);
      return Promise.resolve(tabs);
    },
    get: function(tabId, cb) {
      var tab = getTabListSync().find(function(t) { return t.id === tabId; }) || getTabListSync()[0];
      if (typeof cb === 'function') setTimeout(function() { cb(tab); }, 0);
      return Promise.resolve(tab);
    },
    getCurrent: function(cb) {
      var tab = getTabListSync().find(function(t) { return t.active; }) || getTabListSync()[0];
      if (typeof cb === 'function') setTimeout(function() { cb(tab); }, 0);
      return Promise.resolve(tab);
    },
    create: function(props, cb) {
      var url = (props && props.url) || "";
      if (url && !/^https?:\/\//i.test(url) && !url.startsWith("chrome-extension://")) {
        url = runtimeObj.getURL(url);
      }
      try { if (window.NovaExtBridge) window.NovaExtBridge.createTab(url); } catch (e) {}
      var created = { id: Date.now() % 100000, url: url, active: true };
      if (typeof cb === 'function') setTimeout(function() { cb(created); }, 0);
      return Promise.resolve(created);
    },
    update: function(tabIdOrProps, maybeProps, maybeCb) {
      var props = (typeof tabIdOrProps === 'object') ? tabIdOrProps : (maybeProps || {});
      var cb = (typeof maybeProps === 'function') ? maybeProps : maybeCb;
      if (props && props.url && window.NovaExtBridge) {
        try { window.NovaExtBridge.navigateActiveTab(props.url); } catch (e) {}
      }
      var tab = getTabListSync()[0];
      if (typeof cb === 'function') setTimeout(function() { cb(tab); }, 0);
      return Promise.resolve(tab);
    },
    remove: function(tabIds, cb) {
      if (typeof cb === 'function') setTimeout(function() { cb(); }, 0);
      return Promise.resolve();
    },
    reload: function(tabId, props, cb) {
      if (window.NovaExtBridge) try { window.NovaExtBridge.reloadActiveTab(); } catch (e) {}
      if (typeof cb === 'function') setTimeout(function() { cb(); }, 0);
      return Promise.resolve();
    },
    sendMessage: function(tabId, msg, opts, cb) {
      var callback = typeof opts === 'function' ? opts : cb;
      var replyId = EXT_ID + "_tab_" + (cbCounter++);
      var prom = new Promise(function(resolve) {
        pendingCallbacks[replyId] = function(res) {
          if (callback) try { callback(res); } catch (e) {}
          resolve(res);
        };
      });
      try {
        if (window.NovaExtBridge) {
          window.NovaExtBridge.sendTabMessage(EXT_ID, tabId || -1, JSON.stringify(msg === undefined ? null : msg), replyId);
        }
      } catch (e) {}
      setTimeout(function() {
        if (pendingCallbacks[replyId]) pendingCallbacks[replyId](undefined);
      }, 2500);
      return prom;
    },
    executeScript: function(tabIdOrDetails, maybeDetails, maybeCb) {
      var details = (typeof tabIdOrDetails === 'object') ? tabIdOrDetails : (maybeDetails || {});
      var cb = typeof maybeDetails === 'function' ? maybeDetails : maybeCb;
      if (window.NovaExtBridge) {
        if (details.code) window.NovaExtBridge.executeCodeOnActiveTab(EXT_ID, details.code);
        if (details.file) window.NovaExtBridge.executeFileOnActiveTab(EXT_ID, details.file);
      }
      if (typeof cb === 'function') setTimeout(function() { cb([null]); }, 0);
      return Promise.resolve([null]);
    },
    insertCSS: function(tabIdOrDetails, maybeDetails, maybeCb) {
      var details = (typeof tabIdOrDetails === 'object') ? tabIdOrDetails : (maybeDetails || {});
      var cb = typeof maybeDetails === 'function' ? maybeDetails : maybeCb;
      if (window.NovaExtBridge && details.code) {
        window.NovaExtBridge.insertCssOnActiveTab(EXT_ID, details.code);
      }
      if (typeof cb === 'function') setTimeout(function() { cb(); }, 0);
      return Promise.resolve();
    },
    onUpdated: makeEvent(),
    onActivated: makeEvent(),
    onRemoved: makeEvent(),
    onCreated: makeEvent()
  };

  var scriptingObj = {
    executeScript: function(injection, cb) {
      if (injection && window.NovaExtBridge) {
        if (injection.files && Array.isArray(injection.files)) {
          injection.files.forEach(function(f) { window.NovaExtBridge.executeFileOnActiveTab(EXT_ID, f); });
        }
        if (injection.func) {
          var argsJson = JSON.stringify(injection.args || []);
          var code = "(" + injection.func.toString() + ").apply(null, " + argsJson + ");";
          window.NovaExtBridge.executeCodeOnActiveTab(EXT_ID, code);
        }
      }
      if (typeof cb === 'function') setTimeout(function() { cb([{ result: null }]); }, 0);
      return Promise.resolve([{ result: null }]);
    },
    insertCSS: function(injection, cb) {
      if (injection && window.NovaExtBridge) {
        if (injection.css) window.NovaExtBridge.insertCssOnActiveTab(EXT_ID, injection.css);
        if (injection.files && Array.isArray(injection.files)) {
          injection.files.forEach(function(f) { window.NovaExtBridge.insertCssFileOnActiveTab(EXT_ID, f); });
        }
      }
      if (typeof cb === 'function') setTimeout(function() { cb(); }, 0);
      return Promise.resolve();
    },
    removeCSS: function(injection, cb) {
      if (typeof cb === 'function') setTimeout(function() { cb(); }, 0);
      return Promise.resolve();
    },
    registerContentScripts: function(scripts, cb) {
      if (typeof cb === 'function') setTimeout(function() { cb(); }, 0);
      return Promise.resolve();
    }
  };

  var i18nObj = {
    getUILanguage: function() { return navigator.language || "tr"; },
    getMessage: function(name, subs) {
      var val = LOCALES[name] || LOCALES[(name || "").toLowerCase()] || "";
      if (!val) return "";
      if (Array.isArray(subs)) {
        subs.forEach(function(s, i) { val = val.replace("$" + (i + 1), s); });
      } else if (subs !== undefined && subs !== null) {
        val = val.replace("$1", String(subs));
      }
      return val;
    },
    getAcceptLanguages: function(cb) {
      var langs = ["tr", "en"];
      if (cb) cb(langs);
      return Promise.resolve(langs);
    }
  };

  var actionObj = {
    setBadgeText: function(details, cb) {
      if (window.NovaExtBridge && details) {
        window.NovaExtBridge.setBadgeText(EXT_ID, String(details.text || ""));
      }
      if (cb) cb();
      return Promise.resolve();
    },
    setBadgeBackgroundColor: function(details, cb) {
      if (window.NovaExtBridge && details) {
        var c = details.color;
        var hex = typeof c === 'string' ? c : (Array.isArray(c) ? ('#' + c.slice(0, 3).map(function(v){return ('0' + (v & 255).toString(16)).slice(-2);}).join('')) : "#38BDF8");
        window.NovaExtBridge.setBadgeColor(EXT_ID, hex);
      }
      if (cb) cb();
      return Promise.resolve();
    },
    setTitle: function(details, cb) {
      if (window.NovaExtBridge && details) {
        window.NovaExtBridge.setBadgeTitle(EXT_ID, String(details.title || ""));
      }
      if (cb) cb();
      return Promise.resolve();
    },
    setIcon: function(details, cb) { if (cb) cb(); return Promise.resolve(); },
    onClicked: makeEvent()
  };

  var chromeApi = {
    runtime: runtimeObj,
    storage: storageObj,
    tabs: tabsObj,
    scripting: scriptingObj,
    i18n: i18nObj,
    action: actionObj,
    browserAction: actionObj,
    pageAction: actionObj,
    extension: {
      getURL: runtimeObj.getURL,
      getBackgroundPage: function() { return null; },
      getViews: function() { return []; },
      inIncognitoContext: false
    },
    permissions: {
      contains: function(p, cb) { if (cb) cb(true); return Promise.resolve(true); },
      getAll: function(cb) {
        var all = { permissions: MANIFEST.permissions || [], origins: MANIFEST.host_permissions || ["<all_urls>"] };
        if (cb) cb(all);
        return Promise.resolve(all);
      },
      request: function(p, cb) { if (cb) cb(true); return Promise.resolve(true); },
      remove: function(p, cb) { if (cb) cb(true); return Promise.resolve(true); }
    },
    notifications: {
      create: function(id, opts, cb) {
        var title = (opts && opts.title) || MANIFEST.name || "Eklenti";
        var msg = (opts && opts.message) || "";
        try { if (window.NovaExtBridge) window.NovaExtBridge.showNotification(title, msg); } catch (e) {}
        if (typeof id === 'function') id("nova_n");
        else if (cb) cb(id || "nova_n");
        return Promise.resolve("nova_n");
      },
      clear: function(id, cb) { if (cb) cb(true); return Promise.resolve(true); }
    },
    alarms: {
      create: function(name, info) {
        var delay = ((info && info.delayInMinutes) || 0.1) * 60000;
        setTimeout(function() { chromeApi.alarms.onAlarm._dispatch({ name: name || "default" }); }, Math.min(delay, 300000));
      },
      get: function(name, cb) { if (cb) cb(null); return Promise.resolve(null); },
      getAll: function(cb) { if (cb) cb([]); return Promise.resolve([]); },
      clear: function(name, cb) { if (cb) cb(true); return Promise.resolve(true); },
      onAlarm: makeEvent()
    },
    cookies: {
      get: function(details, cb) {
        var res = null;
        try {
          if (window.NovaExtBridge && details && details.url) {
            var str = window.NovaExtBridge.getCookies(details.url);
            var pair = str.split(';').map(function(s){return s.trim();}).find(function(s){return s.startsWith(details.name + "=");});
            if (pair) res = { name: details.name, value: pair.slice(details.name.length + 1), url: details.url };
          }
        } catch (e) {}
        if (cb) setTimeout(function(){ cb(res); }, 0);
        return Promise.resolve(res);
      },
      getAll: function(details, cb) {
        var list = [];
        try {
          if (window.NovaExtBridge && details && details.url) {
            var str = window.NovaExtBridge.getCookies(details.url);
            if (str) {
              str.split(';').forEach(function(s) {
                var idx = s.indexOf('=');
                if (idx > 0) list.push({ name: s.slice(0, idx).trim(), value: s.slice(idx + 1).trim(), url: details.url });
              });
            }
          }
        } catch (e) {}
        if (cb) setTimeout(function(){ cb(list); }, 0);
        return Promise.resolve(list);
      },
      set: function(details, cb) {
        try {
          if (window.NovaExtBridge && details && details.url && details.name) {
            window.NovaExtBridge.setCookie(details.url, details.name + "=" + (details.value || ""));
          }
        } catch (e) {}
        if (cb) setTimeout(function(){ cb(details); }, 0);
        return Promise.resolve(details);
      }
    },
    contextMenus: { create: function() {}, removeAll: function(cb){ if(cb) cb(); }, onClicked: makeEvent() },
    windows: {
      getCurrent: function(opts, cb) {
        if (typeof opts === 'function') cb = opts;
        var w = { id: 1, focused: true, type: "normal", tabs: getTabListSync() };
        if (cb) cb(w);
        return Promise.resolve(w);
      },
      getAll: function(opts, cb) {
        if (typeof opts === 'function') cb = opts;
        var ws = [{ id: 1, focused: true, type: "normal", tabs: getTabListSync() }];
        if (cb) cb(ws);
        return Promise.resolve(ws);
      },
      create: function(props, cb) {
        tabsObj.create({ url: (props && props.url) || "" }, cb);
      }
    },
    declarativeNetRequest: {
      updateDynamicRules: function(o, cb){ if(cb) cb(); return Promise.resolve(); },
      getDynamicRules: function(cb){ if(cb) cb([]); return Promise.resolve([]); },
      updateEnabledRulesets: function(o, cb){ if(cb) cb(); return Promise.resolve(); }
    },
    webRequest: {
      onBeforeRequest: makeEvent(),
      onBeforeSendHeaders: makeEvent(),
      onHeadersReceived: makeEvent(),
      onCompleted: makeEvent()
    },
    webNavigation: {
      onCompleted: makeEvent(),
      onCommitted: makeEvent(),
      onBeforeNavigate: makeEvent()
    },
    commands: { onCommand: makeEvent(), getAll: function(cb){ if(cb) cb([]); return Promise.resolve([]); } },
    sidePanel: { setPanelBehavior: function(){ return Promise.resolve(); }, open: function(){ return Promise.resolve(); } }
  };

  // For popup/options/background pages, also proxy cross-origin fetch() through native OkHttp to eliminate CORS errors!
  if (CONTEXT_TYPE !== 'content' && typeof global.fetch === 'function' && !global.__novaFetchPatched) {
    global.__novaFetchPatched = true;
    var origFetch = global.fetch.bind(global);
    global.fetch = function(input, init) {
      var url = (typeof input === 'string') ? input : (input && input.url) || "";
      if (/^https?:\/\//i.test(url) && url.indexOf('.nova-ext.local') === -1 && window.NovaExtBridge && window.NovaExtBridge.fetchProxy) {
        return new Promise(function(resolve, reject) {
          try {
            var method = (init && init.method) || "GET";
            var headers = (init && init.headers) ? JSON.stringify(init.headers) : "{}";
            var body = (init && typeof init.body === 'string') ? init.body : "";
            var rawResp = window.NovaExtBridge.fetchProxy(url, method, headers, body);
            var parsed = JSON.parse(rawResp);
            if (parsed.error) {
              origFetch(input, init).then(resolve).catch(reject);
              return;
            }
            var resp = new Response(parsed.body || "", {
              status: parsed.status || 200,
              statusText: parsed.statusText || "OK",
              headers: parsed.headers || { "Content-Type": "text/plain" }
            });
            resolve(resp);
          } catch (e) {
            origFetch(input, init).then(resolve).catch(reject);
          }
        });
      }
      return origFetch(input, init);
    };
  }

  // Expose globally in extension origins, and store isolated reference for content scripts
  global.__novaChromeApis = global.__novaChromeApis || {};
  global.__novaChromeApis[EXT_ID] = chromeApi;

  if (CONTEXT_TYPE !== 'content') {
    global.chrome = chromeApi;
    global.browser = chromeApi;
  } else if (!global.chrome || !global.chrome.storage) {
    // Provide baseline chrome API on pages that content scripts share
    global.chrome = chromeApi;
    global.browser = chromeApi;
  }
})(window);
        """.trimIndent()
    }

    /**
     * Wraps an extension content script file inside an isolated closure where `chrome` and `browser`
     * resolve specifically to that extension's API instance!
     */
    fun wrapContentScript(extensionId: String, rawCode: String, fileName: String): String {
        val idJson = JSONObject.quote(extensionId)
        val safeName = JSONObject.quote(fileName)
        return """
(function(chrome, browser) {
  try {
    $rawCode
  } catch (err) {
    console.warn('[NovaExt CS Error]', $idJson, $safeName, err);
  }
})(window.__novaChromeApis[$idJson], window.__novaChromeApis[$idJson]);
        """.trimIndent()
    }

    /**
     * Injects CSS into a page safely using a tagged <style> element.
     */
    fun wrapCssInjection(extensionId: String, cssCode: String, idSuffix: String): String {
        val encodedCss = JSONObject.quote(cssCode)
        val styleId = JSONObject.quote("nova-ext-css-$extensionId-$idSuffix")
        return """
(function() {
  var id = $styleId;
  if (document.getElementById(id)) return;
  var style = document.createElement('style');
  style.id = id;
  style.textContent = $encodedCss;
  (document.head || document.documentElement).appendChild(style);
})();
        """.trimIndent()
    }
}
