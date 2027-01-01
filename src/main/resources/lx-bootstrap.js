(() => {
  let host = null;
  let source = null;
  let profile = null;
  let requestHandler = null;
  let initialized = false;
  let updateAlertShown = false;
  let EVENT_NAMES = { request: 'request', inited: 'inited', updateAlert: 'updateAlert' };
  const RUNTIME_BASELINE = {
    dateNow: Date.now,
    jsonStringify: JSON.stringify,
    objectToString: Object.prototype.toString
  };
  const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

  function fromBase64(text) {
    text = String(text || '').replace(/[^A-Za-z0-9+/=]/g, '');
    const out = [];
    let buffer = 0, bits = 0;
    for (let i = 0; i < text.length; i++) {
      const ch = text[i];
      if (ch === '=') break;
      const value = B64.indexOf(ch);
      if (value < 0) continue;
      buffer = (buffer << 6) | value;
      bits += 6;
      if (bits >= 8) { bits -= 8; out.push((buffer >> bits) & 255); }
    }
    return new Uint8Array(out);
  }
  function toBase64(bytes) {
    const u = toBytes(bytes);
    let out = '';
    for (let i = 0; i < u.length; i += 3) {
      const a = u[i], b = i + 1 < u.length ? u[i + 1] : 0, c = i + 2 < u.length ? u[i + 2] : 0;
      out += B64[a >> 2] + B64[((a & 3) << 4) | (b >> 4)];
      out += i + 1 < u.length ? B64[((b & 15) << 2) | (c >> 6)] : '=';
      out += i + 2 < u.length ? B64[c & 63] : '=';
    }
    return out;
  }
  function toBytes(value, encoding) {
    if (value instanceof Uint8Array) return value;
    if (value instanceof ArrayBuffer) return new Uint8Array(value);
    if (ArrayBuffer.isView(value)) return new Uint8Array(value.buffer, value.byteOffset, value.byteLength);
    if (Array.isArray(value)) return Uint8Array.from(value, n => Number(n) & 255);
    if (typeof value === 'number') return new Uint8Array(Math.max(0, value | 0));
    if (value == null) return new Uint8Array(0);
    if (typeof value !== 'string') return toBytes(String(value));
    const enc = String(encoding || 'utf8').toLowerCase();
    if (enc === 'base64') return fromBase64(value);
    if (enc === 'hex') {
      const clean = value.replace(/[^0-9a-fA-F]/g, '');
      const out = new Uint8Array(Math.floor(clean.length / 2));
      for (let i = 0; i < out.length; i++) out[i] = parseInt(clean.substr(i * 2, 2), 16);
      return out;
    }
    if (enc === 'binary' || enc === 'latin1') {
      const out = new Uint8Array(value.length);
      for (let i = 0; i < value.length; i++) out[i] = value.charCodeAt(i) & 255;
      return out;
    }
    if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(value);
    const utf8 = unescape(encodeURIComponent(value));
    return Uint8Array.from(utf8, ch => ch.charCodeAt(0));
  }
  function bytesToString(value, encoding) {
    const bytes = toBytes(value);
    const enc = String(encoding || 'utf8').toLowerCase();
    if (enc === 'base64') return toBase64(bytes);
    if (enc === 'hex') return Array.from(bytes, b => (b & 255).toString(16).padStart(2, '0')).join('');
    if (enc === 'binary' || enc === 'latin1') {
      let s = '';
      for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
      return s;
    }
    if (typeof TextDecoder !== 'undefined') return new TextDecoder(enc === 'utf-8' ? 'utf-8' : enc).decode(bytes);
    return decodeURIComponent(escape(Array.from(bytes, b => String.fromCharCode(b)).join('')));
  }

  class LxBuffer extends Uint8Array {
    static from(value, encoding) { return new LxBuffer(toBytes(value, encoding)); }
    static alloc(size, fill) {
      const b = new LxBuffer(new Uint8Array(Math.max(0, size | 0)));
      if (fill != null) {
        const n = typeof fill === 'string' ? fill.charCodeAt(0) : Number(fill);
        b.fill(n & 255);
      }
      return b;
    }
    static isBuffer(value) { return value instanceof LxBuffer; }
    static isEncoding(enc) { return ['utf8', 'utf-8', 'base64', 'hex', 'binary', 'latin1'].includes(String(enc).toLowerCase()); }
    static byteLength(value, encoding) { return toBytes(value, encoding).length; }
    static concat(list, totalLength) {
      const arrays = Array.from(list || [], x => toBytes(x));
      const total = totalLength == null ? arrays.reduce((n, a) => n + a.length, 0) : totalLength;
      const out = new LxBuffer(new Uint8Array(total));
      let at = 0;
      for (const array of arrays) {
        if (at >= total) break;
        const slice = array.length <= total - at ? array : array.subarray(0, total - at);
        out.set(slice, at);
        at += slice.length;
      }
      return out;
    }
    constructor(value) { super(value); }
    toString(encoding, start, end) {
      return bytesToString(this.subarray(start || 0, end == null ? this.length : end), encoding || 'utf8');
    }
    reverse() { return super.reverse(); }
  }

  function installDesktopGlobals() {
    function makeEventTarget() {
      const listeners = new Map();
      return {
        addEventListener(type, handler) {
          if (typeof handler !== 'function') return;
          const list = listeners.get(String(type)) || [];
          if (!list.includes(handler)) list.push(handler);
          listeners.set(String(type), list);
        },
        removeEventListener(type, handler) {
          const list = listeners.get(String(type));
          if (!list) return;
          const index = list.indexOf(handler);
          if (index >= 0) list.splice(index, 1);
        },
        dispatchEvent(event) {
          const list = listeners.get(String(event && event.type)) || [];
          for (const handler of list.slice()) {
            try { handler.call(this, event); } catch (_) {}
          }
          return true;
        }
      };
    }

    function makeStorage() {
      const values = new Map();
      return {
        getItem(key) { const k = String(key); return values.has(k) ? values.get(k) : null; },
        setItem(key, value) { values.set(String(key), String(value)); },
        removeItem(key) { values.delete(String(key)); },
        clear() { values.clear(); },
        key(index) { return Array.from(values.keys())[Number(index) | 0] || null; },
        get length() { return values.size; }
      };
    }

    function makeElement(tagName) {
      const attributes = new Map();
      const children = [];
      const target = makeEventTarget();
      const element = Object.assign(target, {
        nodeType: 1,
        tagName: String(tagName || 'div').toUpperCase(),
        localName: String(tagName || 'div').toLowerCase(),
        id: '',
        className: '',
        style: {},
        dataset: {},
        children,
        childNodes: children,
        parentNode: null,
        textContent: '',
        innerHTML: '',
        hidden: false,
        appendChild(child) {
          if (child == null) return child;
          children.push(child);
          if (child && typeof child === 'object') child.parentNode = this;
          return child;
        },
        removeChild(child) {
          const index = children.indexOf(child);
          if (index >= 0) children.splice(index, 1);
          if (child && typeof child === 'object') child.parentNode = null;
          return child;
        },
        replaceChildren(...nodes) {
          children.splice(0, children.length, ...nodes);
        },
        setAttribute(name, value) { attributes.set(String(name), String(value)); },
        getAttribute(name) { return attributes.has(String(name)) ? attributes.get(String(name)) : null; },
        removeAttribute(name) { attributes.delete(String(name)); },
        hasAttribute(name) { return attributes.has(String(name)); },
        querySelector() { return null; },
        querySelectorAll() { return []; }
      });
      element.parentElement = null;
      return element;
    }

    const location = Object.freeze({
      href: 'data:text/html;charset=UTF-8,',
      origin: 'null',
      protocol: 'data:',
      host: '',
      hostname: '',
      port: '',
      pathname: '',
      search: '',
      hash: '',
      assign() {},
      replace() {},
      reload() {}
    });
    const history = Object.freeze({
      length: 1,
      state: null,
      scrollRestoration: 'auto',
      back() {},
      forward() {},
      go() {},
      pushState() {},
      replaceState() {}
    });
    const documentElement = makeElement('html');
    const head = makeElement('head');
    const body = makeElement('body');
    documentElement.appendChild(head);
    documentElement.appendChild(body);
    const documentTarget = makeEventTarget();
    const document = Object.assign(documentTarget, {
      nodeType: 9,
      readyState: 'complete',
      visibilityState: 'visible',
      hidden: false,
      characterSet: 'UTF-8',
      charset: 'UTF-8',
      contentType: 'text/html',
      URL: location.href,
      documentURI: location.href,
      referrer: '',
      title: 'User api',
      location,
      defaultView: null,
      documentElement,
      head,
      body,
      cookie: '',
      createElement(tagName) { return makeElement(tagName); },
      createTextNode(text) { return { nodeType: 3, textContent: String(text), parentNode: null }; },
      createDocumentFragment() { const fragment = makeElement('fragment'); fragment.nodeType = 11; return fragment; },
      getElementById() { return null; },
      getElementsByTagName() { return []; },
      getElementsByClassName() { return []; },
      querySelector() { return null; },
      querySelectorAll() { return []; }
    });

    const navProfile = profile.navigator || {};
    const navigator = Object.freeze({
      userAgent: navProfile.userAgent,
      appVersion: navProfile.appVersion,
      appName: navProfile.appName || 'Netscape',
      platform: navProfile.platform || 'Win32',
      vendor: navProfile.vendor || '',
      product: navProfile.product || 'Gecko',
      language: navProfile.language || 'zh-CN',
      languages: Object.freeze(Array.from(navProfile.languages || ['zh-CN', 'zh', 'en'])),
      webdriver: navProfile.webdriver === true,
      onLine: navProfile.onLine !== false,
      hardwareConcurrency: Number(navProfile.hardwareConcurrency || 4),
      deviceMemory: Number(navProfile.deviceMemory || 8),
      cookieEnabled: navProfile.cookieEnabled !== false,
      doNotTrack: navProfile.doNotTrack == null ? null : navProfile.doNotTrack,
      maxTouchPoints: Number(navProfile.maxTouchPoints || 0)
    });

    const performanceOrigin = host.__lxNanoTime();
    const performance = Object.freeze({
      timeOrigin: Date.now(),
      now() { return (host.__lxNanoTime() - performanceOrigin) / 1000000; },
      mark() {},
      measure() {},
      clearMarks() {},
      clearMeasures() {}
    });

    const crypto = Object.freeze({
      getRandomValues(array) {
        if (!array || typeof array.length !== 'number') throw new TypeError('ArrayBufferView required');
        const bytes = toBytes(host.__lxRandomHex(array.length), 'hex');
        for (let i = 0; i < array.length; i++) array[i] = bytes[i] & 255;
        return array;
      },
      randomUUID() {
        const bytes = toBytes(host.__lxRandomHex(16), 'hex');
        bytes[6] = (bytes[6] & 15) | 64;
        bytes[8] = (bytes[8] & 63) | 128;
        const hex = Array.from(bytes, b => (b & 255).toString(16).padStart(2, '0')).join('');
        return `${hex.slice(0, 4)}-${hex.slice(4, 6)}-${hex.slice(6, 8)}-${hex.slice(8, 10)}-${hex.slice(10)}`;
      }
    });

    const writable = (value) => ({ value, writable: false, configurable: true, enumerable: true });
    globalThis.window = globalThis;
    globalThis.self = globalThis;
    globalThis.document = document;
    globalThis.navigator = navigator;
    globalThis.location = location;
    globalThis.history = history;
    const screenProfile = profile.screen || {};
    const screenWidth = Number(screenProfile.width || 1280);
    const screenHeight = Number(screenProfile.height || 720);
    globalThis.screen = Object.freeze({
      width: screenWidth,
      height: screenHeight,
      availWidth: Number(screenProfile.availWidth || screenWidth),
      availHeight: Number(screenProfile.availHeight || screenHeight),
      colorDepth: Number(screenProfile.colorDepth || 24),
      pixelDepth: Number(screenProfile.pixelDepth || 24)
    });
    globalThis.innerWidth = screenWidth;
    globalThis.innerHeight = screenHeight;
    globalThis.outerWidth = screenWidth;
    globalThis.outerHeight = screenHeight;
    globalThis.devicePixelRatio = Number(screenProfile.devicePixelRatio || 1);
    globalThis.localStorage = makeStorage();
    globalThis.sessionStorage = makeStorage();
    globalThis.performance = performance;
    globalThis.crypto = crypto;
    globalThis.requestAnimationFrame = (callback) => {
      const id = Promise.resolve().then(() => callback(performance.now()));
      return id;
    };
    globalThis.cancelAnimationFrame = () => {};
    document.defaultView = globalThis;
    Object.defineProperty(globalThis, 'window', writable(globalThis));
    Object.defineProperty(globalThis, 'self', writable(globalThis));
    Object.defineProperty(globalThis, 'document', writable(document));
    Object.defineProperty(globalThis, 'navigator', writable(navigator));
  }

  function installGlobals() {
    installDesktopGlobals();
    if (typeof globalThis.Buffer === 'undefined') globalThis.Buffer = LxBuffer;
    if (typeof globalThis.atob === 'undefined') globalThis.atob = text => bytesToString(fromBase64(text), 'binary');
    if (typeof globalThis.btoa === 'undefined') globalThis.btoa = text => {
      const bytes = new Uint8Array(text.length);
      for (let i = 0; i < text.length; i++) bytes[i] = text.charCodeAt(i) & 255;
      return toBase64(bytes);
    };
    if (typeof globalThis.console === 'undefined') {
      globalThis.console = {
        log: (...args) => host.__lxLog('log', args.map(String).join(' ')),
        warn: (...args) => host.__lxLog('warn', args.map(String).join(' ')),
        error: (...args) => host.__lxLog('error', args.map(String).join(' '))
      };
    }
    if (typeof globalThis.setTimeout === 'undefined') {
      globalThis.setTimeout = (fn, _ms, ...args) => {
        try { if (typeof fn === 'function') Promise.resolve().then(() => fn(...args)); } catch (_) {}
        return 0;
      };
      globalThis.clearTimeout = () => {};
      globalThis.setInterval = () => 0;
      globalThis.clearInterval = () => {};
    }
  }
  function httpRequest(url, options, callback) {
    options = options || {};
    const headers = Object.assign({}, options.headers || {});
    let body = options.body;
    if (body != null && typeof body !== 'string' && !(body instanceof Uint8Array)) {
      body = JSON.stringify(body);
      if (!headers['Content-Type'] && !headers['content-type']) headers['Content-Type'] = 'application/json';
    } else if (body instanceof Uint8Array) {
      body = bytesToString(body, 'utf8');
    }
    const form = (options.form || options.formData) ? JSON.stringify(options.form || options.formData) : '';
    const method = String(options.method || 'GET').toUpperCase();
    const defaultTimeout = Number(profile.request && profile.request.defaultTimeoutMs || 60000);
    const maxTimeout = Number(profile.request && profile.request.maxTimeoutMs || 60000);
    const timeout = typeof options.timeout === 'number' ? Math.min(options.timeout, maxTimeout) : defaultTimeout;
    try {
      const raw = host.__lxDoRequest(String(url), method, JSON.stringify(headers),
        body == null ? '' : String(body), form, timeout | 0);
      const envelope = JSON.parse(raw);
      if (envelope.error) throw new Error(envelope.error);
      const original = envelope.body == null ? '' : String(envelope.body);
      let parsed = original;
      try { parsed = JSON.parse(original); } catch (_) {}
      const response = {
        statusCode: envelope.statusCode,
        statusMessage: envelope.statusMessage || '',
        headers: envelope.headers || {},
        bytes: envelope.bytes || original.length,
        raw: LxBuffer.from(original, 'utf8'),
        body: parsed
      };
      if (typeof callback === 'function') callback.call(null, null, response, parsed);
    } catch (error) {
      if (typeof callback === 'function') callback.call(null, error, null, null);
    }
    return () => {};
  }

  function installLx() {
    EVENT_NAMES = profile.eventNames;
    const utils = {
      crypto: {
        aesEncrypt(buffer, mode, key, iv) {
          const result = host.__lxAesEncryptBase64(
            toBase64(buffer), String(mode), toBase64(key), iv == null ? '' : toBase64(iv));
          return LxBuffer.from(result, 'base64');
        },
        rsaEncrypt(buffer, key) {
          return LxBuffer.from(host.__lxRsaEncryptBase64(toBase64(buffer), String(key)), 'base64');
        },
        randomBytes(size) {
          return LxBuffer.from(host.__lxRandomHex(Number(size) | 0), 'hex');
        },
        md5(text) { return host.__lxMd5Hex(String(text)); }
      },
      buffer: {
        from(value, encoding) { return LxBuffer.from(value, encoding); },
        bufToString(value, format) { return bytesToString(value, format); }
      },
      zlib: {
        inflate(value) {
          return Promise.resolve(LxBuffer.from(host.__lxZlib('inflate', toBase64(value)), 'base64'));
        },
        deflate(value) {
          return Promise.resolve(LxBuffer.from(host.__lxZlib('deflate', toBase64(value)), 'base64'));
        }
      }
    };
    const lx = {
      EVENT_NAMES,
      version: profile.protocolVersion,
      env: profile.environment,
      currentScriptInfo: {
        name: source.name,
        description: source.description,
        version: source.version,
        author: source.author,
        homepage: source.homepage,
        rawScript: host.__lxScriptRaw()
      },
      request: httpRequest,
      on(eventName, handler) {
        if (eventName !== EVENT_NAMES.request) {
          return Promise.reject(new Error('The event is not supported: ' + eventName));
        }
        requestHandler = handler;
        return Promise.resolve();
      },
      send(eventName, data) {
        if (eventName === EVENT_NAMES.inited) {
          if (initialized) return Promise.reject(new Error('Script is inited'));
          if (!data || typeof data !== 'object') {
            return Promise.reject(new Error('Missing required parameter init info'));
          }
          const clean = {};
          const allowed = Array.from(profile.supportedSources || []);
          for (const key of allowed) {
            const value = data.sources && data.sources[key];
            const rule = profile.sourceRules && profile.sourceRules[key];
            if (!value || value.type !== 'music' || !rule) continue;
            clean[key] = {
              name: value.name || key,
              type: 'music',
              actions: Array.from(rule.actions || []).filter(action => Array.from(value.actions || []).includes(action)),
              qualitys: Array.from(rule.qualities || []).filter(quality => Array.from(value.qualitys || []).includes(quality))
            };
          }
          initialized = true;
          globalThis.__lxInitialized = true;
          host.__lxOnInited(JSON.stringify(clean));
          return Promise.resolve();
        }
        if (eventName === EVENT_NAMES.updateAlert) {
          if (updateAlertShown) return Promise.reject(new Error('The update alert can only be called once.'));
          if (!data || typeof data !== 'object' || !data.log || typeof data.log !== 'string') {
            return Promise.reject(new Error('log is required.'));
          }
          const logLimit = Number(profile.limits && profile.limits.updateLogLength || 1024);
          const urlLimit = Number(profile.limits && profile.limits.updateUrlLength || 1024);
          let log = data.log.length > logLimit ? data.log.substring(0, logLimit) + '...' : data.log;
          let updateUrl = '';
          if (typeof data.updateUrl === 'string' && data.updateUrl.length <= urlLimit && /^https?:\/\/\S/.test(data.updateUrl)) {
            updateUrl = data.updateUrl;
          }
          updateAlertShown = true;
          host.__lxOnUpdateAlert(JSON.stringify({ log, updateUrl }));
          return Promise.resolve();
        }
        return Promise.reject(new Error('The event is not supported: ' + eventName));
      },
      utils
    };
    RUNTIME_BASELINE.lxRequest = lx.request;
    RUNTIME_BASELINE.lxOn = lx.on;
    RUNTIME_BASELINE.lxSend = lx.send;
    Object.freeze(RUNTIME_BASELINE);    Object.freeze(EVENT_NAMES);
    Object.freeze(utils.crypto);
    Object.freeze(utils.buffer);
    Object.freeze(utils.zlib);
    Object.freeze(utils);
    Object.freeze(lx.currentScriptInfo);
    Object.freeze(lx);
    try {
      Object.defineProperty(globalThis, 'lx',
        { value: lx, writable: false, configurable: false, enumerable: true });
    } catch (_) {
      globalThis.lx = lx;
    }
  }

  globalThis.__lxInit = (hostObject, sourceJson, profileJson) => {
    host = hostObject;
    source = JSON.parse(sourceJson);
    profile = JSON.parse(profileJson);
    installGlobals();
    installLx();
  };

  globalThis.__lxRuntimeProbe = () => {
    const checks = {};
    const env = lx && lx.env;
    checks.lx_structure = !!(globalThis.lx && globalThis.lx.EVENT_NAMES &&
      globalThis.lx.utils && globalThis.lx.utils.buffer &&
      typeof globalThis.lx.utils.buffer.from === 'function' &&
      typeof globalThis.lx.utils.buffer.bufToString === 'function');
    checks.desktop_dom = env !== 'desktop' || (typeof window !== 'undefined' &&
      typeof document !== 'undefined' && typeof navigator !== 'undefined' &&
      typeof document.createElement === 'function');
    checks.invalid_env = env === 'desktop';
    checks.api_hook = Date.now === RUNTIME_BASELINE.dateNow &&
      JSON.stringify === RUNTIME_BASELINE.jsonStringify &&
      Object.prototype.toString === RUNTIME_BASELINE.objectToString &&
      lx.request === RUNTIME_BASELINE.lxRequest &&
      lx.on === RUNTIME_BASELINE.lxOn && lx.send === RUNTIME_BASELINE.lxSend;
    checks.util_probe = typeof lx.utils.crypto.md5 === 'function' &&
      typeof lx.utils.crypto.aesEncrypt === 'function' &&
      typeof lx.utils.crypto.rsaEncrypt === 'function' &&
      typeof lx.utils.crypto.randomBytes === 'function' &&
      typeof lx.utils.buffer.from === 'function' && typeof lx.utils.zlib.inflate === 'function';
    checks.util_md5_mismatch = lx.utils.crypto.md5('lx-runtime-probe') === '558a438bdaf4ccac55ef86a23e65972a';
    const stack = String((new Error('lx-runtime-probe')).stack || '');
    checks.stack_anomaly = !/node:vm|node_modules|com\\.oracle\\.truffle|java\\.lang/i.test(stack);
    checks.node_process = typeof process === 'undefined' ||
      !process || typeof process.versions !== 'object' || !process.versions.node;
    checks.deno_bun = typeof Deno === 'undefined' && typeof Bun === 'undefined';
    checks.cjs_require = typeof require === 'undefined' && typeof __dirname === 'undefined' &&
      typeof module === 'undefined' && typeof exports === 'undefined';
    const rawScript = lx.currentScriptInfo && lx.currentScriptInfo.rawScript;
    checks.code_tamper = typeof rawScript === 'string' &&
      rawScript === host.__lxScriptRaw() &&
      lx.utils.crypto.md5(rawScript) === host.__lxScriptMd5Hex();
    const started = performance.now();
    let sample = '';
    for (let i = 0; i < 32; i++) sample = lx.utils.crypto.md5('spw-lx-runtime-probe-' + i);
    const elapsedMs = performance.now() - started;
    checks.timing_debug = Number.isFinite(elapsedMs) && elapsedMs <= Number(profile.timingMaxMs || 1500);
    checks.vm_hash_mismatch = host.__lxSourceInitAccepted() === true;
    const expectedChecks = Array.from(profile.environmentChecks || Object.keys(checks));
    for (const id of expectedChecks) if (!(id in checks)) checks[id] = false;
    const serverChecks = ['vm_hash_mismatch'];
    const localChecks = expectedChecks.filter(key => !serverChecks.includes(key));
    const localPassed = localChecks.filter(key => checks[key] === true).length;
    const serverPassed = serverChecks.filter(key => checks[key] === true).length;
    return {
      environment: env,
      version: lx && lx.version,
      probeElapsedMs: elapsedMs,
      rawScriptLength: typeof rawScript === 'string' ? rawScript.length : 0,
      compatibility: {
        upstream: 'lyswhut/lx-music-desktop',
        latestStable: profile.latestStable,
        previousStable: profile.previousStable,
        protocolVersion: profile.protocolVersion,
        electron: profile.electron,
        chromium: profile.chromium,
        checkedAt: profile.checkedAt,
        nextAuditDue: profile.nextAuditDue,
        parityClasses: profile.parityClasses
      },
      checks,
      localPassed,
      localTotal: localChecks.length,
      serverPassed,
      serverTotal: serverChecks.length,
      serverChecks,
      totalPassed: localPassed + serverPassed,
      totalChecks: expectedChecks.length,
      allPassed: localPassed === localChecks.length && serverPassed === serverChecks.length
    };
  };

  globalThis.__lxDispatchRequest = (key, requestJson) => {
    if (typeof requestHandler !== 'function') {
      host.__lxOnResponse(key, false, 'Request event is not defined');
      return;
    }
    let request;
    try {
      request = JSON.parse(requestJson);
    } catch (_) {
      host.__lxOnResponse(key, false, 'Invalid request');
      return;
    }
    let result;
    try {
      result = requestHandler.call(globalThis, request);
    } catch (error) {
      host.__lxOnResponse(key, false, error && error.message ? error.message : String(error));
      return;
    }
    Promise.resolve(result).then(value => {
      let text;
      if (value != null && typeof value === 'object') {
        text = JSON.stringify(value.url != null ? { url: value.url } : value);
      } else {
        text = value == null ? '' : String(value);
      }
      host.__lxOnResponse(key, true, text);
    }, error => {
      host.__lxOnResponse(key, false, error && error.message ? error.message : String(error));
    });
  };
})();
