(() => {
  let host = null;
  let source = null;
  let requestHandler = null;
  let initialized = false;
  const EVENT_NAMES = { request: 'request', inited: 'inited', updateAlert: 'updateAlert' };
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

  function installGlobals() {
    if (typeof globalThis.window === 'undefined') {
      try { Object.defineProperty(globalThis, 'window', { value: globalThis, configurable: true }); }
      catch (_) { globalThis.window = globalThis; }
    }
    if (typeof globalThis.self === 'undefined') globalThis.self = globalThis;
    if (typeof globalThis.global === 'undefined') globalThis.global = globalThis;
    if (typeof globalThis.Buffer === 'undefined') globalThis.Buffer = LxBuffer;
    if (typeof globalThis.atob === 'undefined') globalThis.atob = text => bytesToString(fromBase64(text), 'binary');
    if (typeof globalThis.btoa === 'undefined') globalThis.btoa = text => {
      const bytes = new Uint8Array(text.length);
      for (let i = 0; i < text.length; i++) bytes[i] = text.charCodeAt(i) & 255;
      return toBase64(bytes);
    };
    if (typeof globalThis.performance === 'undefined') globalThis.performance = { now: () => Date.now() };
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
    const timeout = typeof options.timeout === 'number' ? options.timeout : 60000;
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
      version: '2.0.0',
      env: 'desktop',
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
          const allowed = ['kw', 'kg', 'tx', 'wy', 'mg', 'local'];
          const allQuality = ['128k', '320k', 'flac', 'flac24bit'];
          for (const key of allowed) {
            const value = data.sources && data.sources[key];
            if (!value || value.type !== 'music') continue;
            clean[key] = {
              name: value.name || key,
              type: 'music',
              actions: Array.from(value.actions || []).filter(action => ['musicUrl', 'lyric', 'pic'].includes(action)),
              qualitys: allQuality.filter(quality => Array.from(value.qualitys || []).includes(quality))
            };
          }
          initialized = true;
          globalThis.__lxInitialized = true;
          host.__lxOnInited(JSON.stringify(clean));
          return Promise.resolve();
        }
        if (eventName === EVENT_NAMES.updateAlert) return Promise.resolve();
        return Promise.reject(new Error('The event is not supported: ' + eventName));
      },
      utils
    };
    try {
      Object.defineProperty(globalThis, 'lx',
        { value: lx, writable: false, configurable: false, enumerable: true });
    } catch (_) {
      globalThis.lx = lx;
    }
  }

  globalThis.__lxInit = (hostObject, sourceJson) => {
    host = hostObject;
    source = JSON.parse(sourceJson);
    installGlobals();
    installLx();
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
