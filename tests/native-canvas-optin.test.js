const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const src = fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'app.js'), 'utf8');

function extractMethod(name) {
  const start = src.indexOf(`  ${name}() {`) >= 0 ? src.indexOf(`  ${name}() {`) : src.indexOf(`  async ${name}() {`);
  assert.ok(start >= 0, `${name} not found`);
  let depth = 0;
  for (let i = src.indexOf('{', start); i < src.length; i++) {
    if (src[i] === '{') depth++;
    else if (src[i] === '}' && --depth === 0) return src.slice(start, i + 1);
  }
  throw new Error('unbalanced');
}

function makeApp(flag) {
  const body = [extractMethod('isNativeCanvasEnabled'), extractMethod('openNativeCanvasControls'),
    extractMethod('openNativeCanvasPreview')].join(',\n');
  let shown = 0;
  const plugin = { show: async () => { shown++; return { action: 'close' }; } };
  const window = { Capacitor: { isNativePlatform: () => true, isPluginAvailable: () => true,
    Plugins: { NativeCanvasControls: plugin, NativeCanvasPreview: plugin } } };
  const localStorage = { getItem: k => (k === 'mitrava_native_canvas' ? flag : null) };
  const factory = new Function('window', 'localStorage', 'document', 'ScrapFirebase', `return {${body}};`);
  const app = factory(window, localStorage, { body: { classList: { add() {}, remove() {} } } }, {});
  Object.assign(app, { activeScreen: 'screen-canvas', currentRoomId: 'r1', getSavedTheme: () => 'dark' });
  return { app, shown: () => shown };
}

test('native canvas is off by default', async () => {
  for (const flag of [null, 'off', 'true', '']) {
    const { app, shown } = makeApp(flag);
    assert.equal(app.isNativeCanvasEnabled(), false);
    assert.equal(await app.openNativeCanvasControls(), false);
    assert.equal(await app.openNativeCanvasPreview(), false);
    assert.equal(shown(), 0);
  }
});

test('native canvas opens only when explicitly opted in', async () => {
  const { app, shown } = makeApp('on');
  assert.equal(app.isNativeCanvasEnabled(), true);
  assert.equal(await app.openNativeCanvasControls(), true);
  assert.equal(shown(), 1);
});

test('storage failure keeps native canvas disabled', () => {
  const { app } = makeApp('on');
  const fn = new Function('localStorage', `return ({${extractMethod('isNativeCanvasEnabled')}}).isNativeCanvasEnabled();`);
  assert.equal(fn({ getItem() { throw new Error('denied'); } }), false);
});
