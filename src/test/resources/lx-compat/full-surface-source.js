/**
 * @name LX Compatibility Fixture
 * @description Deterministic offline fixture for the LX 2.0.0 user_api contract.
 * @version 1.0.0
 * @author Lxs4Spw
 * @homepage https://example.test/lx-compat
 */
const { EVENT_NAMES, on, send } = window.lx
const musicUrl = ({ source, info }) => {
  const digest = lx.utils.crypto.md5(source + ':' + info.type + ':' + (info.musicInfo.songmid || ''))
  const label = Buffer.from('5Lit5paH', 'base64').toString('utf8')
  return Promise.resolve('https://example.test/' + source + '/' + info.type + '/' + digest + '/' + encodeURIComponent(label))
}
on(EVENT_NAMES.request, request => {
  if (request.action === 'musicUrl') return musicUrl(request)
  if (request.action === 'lyric') {
    return Promise.resolve({ lyric: '[00:00.00]fixture', tlyric: '[00:00.00]translation' })
  }
  if (request.action === 'pic') return Promise.resolve('https://example.test/cover.jpg')
  return Promise.reject(new Error('unsupported action'))
})
send(EVENT_NAMES.updateAlert, {
  log: 'Fixture update alert',
  updateUrl: 'https://example.test/lx-compat/update'
})
send(EVENT_NAMES.inited, {
  sources: {
    wy: { name: 'Fixture Online', type: 'music', actions: ['musicUrl','lyric'], qualitys: ['128k','320k'] },
    local: { name: 'Fixture Local', type: 'music', actions: ['musicUrl','lyric','pic'], qualitys: [] }
  }
})
