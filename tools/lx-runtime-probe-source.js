/**
 * @name LX Runtime Probe
 * @description 采集 LX Music 用户音源桌面运行特征，不上传曲目、账号或请求数据。
 * @version 1.0.0
 * @author Lxs4Spw
 * @homepage https://github.com/Yumu-banxia/spw-lx-music-source
 */
const { EVENT_NAMES, on, send } = window.lx

const safe = (value, fallback) => value == null ? fallback : value
const hasFunction = (object, name) => typeof object === 'object' && object !== null && typeof object[name] === 'function'
const stack = String((new Error('lx-runtime-probe')).stack || '')
const started = typeof performance === 'object' ? performance.now() : 0
let digest = ''
for (let index = 0; index < 32; index++) digest = lx.utils.crypto.md5('spw-lx-runtime-probe-' + index)
const elapsed = typeof performance === 'object' ? performance.now() - started : -1

const report = {
  schemaVersion: 1,
  protocolVersion: safe(lx.version, ''),
  environment: safe(lx.env, ''),
  eventNames: Object.fromEntries(Object.entries(lx.EVENT_NAMES || {}).sort()),
  api: {
    request: typeof lx.request === 'function',
    send: typeof lx.send === 'function',
    on: typeof lx.on === 'function',
    currentScriptInfo: typeof lx.currentScriptInfo === 'object' && lx.currentScriptInfo !== null
  },
  utils: {
    md5: hasFunction(lx.utils && lx.utils.crypto, 'md5'),
    aesEncrypt: hasFunction(lx.utils && lx.utils.crypto, 'aesEncrypt'),
    rsaEncrypt: hasFunction(lx.utils && lx.utils.crypto, 'rsaEncrypt'),
    randomBytes: hasFunction(lx.utils && lx.utils.crypto, 'randomBytes'),
    bufferFrom: hasFunction(lx.utils && lx.utils.buffer, 'from'),
    bufferToString: hasFunction(lx.utils && lx.utils.buffer, 'bufToString'),
    inflate: hasFunction(lx.utils && lx.utils.zlib, 'inflate'),
    deflate: hasFunction(lx.utils && lx.utils.zlib, 'deflate')
  },
  navigator: typeof navigator === 'object' && navigator !== null ? {
    userAgent: safe(navigator.userAgent, ''),
    appVersion: safe(navigator.appVersion, ''),
    appName: safe(navigator.appName, ''),
    platform: safe(navigator.platform, ''),
    vendor: safe(navigator.vendor, ''),
    language: safe(navigator.language, ''),
    hardwareConcurrency: navigator.hardwareConcurrency,
    webdriver: navigator.webdriver,
    maxTouchPoints: navigator.maxTouchPoints
  } : null,
  globals: {
    window: typeof window !== 'undefined',
    document: typeof document !== 'undefined',
    navigator: typeof navigator !== 'undefined',
    location: typeof location !== 'undefined',
    performance: typeof performance !== 'undefined',
    crypto: typeof crypto !== 'undefined',
    Buffer: typeof Buffer !== 'undefined',
    process: typeof process !== 'undefined',
    require: typeof require !== 'undefined',
    module: typeof module !== 'undefined',
    Deno: typeof Deno !== 'undefined',
    Bun: typeof Bun !== 'undefined'
  },
  stackClasses: {
    nodeVm: /node:vm/i.test(stack),
    nodeModules: /node_modules/i.test(stack),
    java: /java\./i.test(stack),
    graal: /oracle\.truffle|graal/i.test(stack)
  },
  timing: {
    digest: digest,
    elapsedMs: elapsed
  }
}

on(EVENT_NAMES.request, () => Promise.resolve('https://example.invalid/lx-runtime-probe'))
send(EVENT_NAMES.inited, {
  sources: {
    local: { name: 'LX Runtime Probe', type: 'music', actions: ['musicUrl'], qualitys: [] }
  }
})

lx.request('http://127.0.0.1:19876/lx-runtime-probe', {
  method: 'post',
  timeout: 10000,
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify(report)
}, () => {})
