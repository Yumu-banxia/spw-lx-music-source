/**
 * @name LX Invalid Fixture
 * @description Returns a non-HTTP URL to verify the musicUrl restriction.
 * @version 1.0.0
 */
const { EVENT_NAMES, on, send } = window.lx
on(EVENT_NAMES.request, () => Promise.resolve('file:///not-allowed'))
send(EVENT_NAMES.inited, {
  sources: { wy: { type: 'music', actions: ['musicUrl'], qualitys: ['128k'] } }
})
