const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const src = fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'app.js'), 'utf8');
function extract(name) {
  let start = src.indexOf(`\n  async ${name}(`);
  if (start < 0) start = src.indexOf(`\n  ${name}(`);
  assert.ok(start >= 0, name);
  start += 1;
  let depth = 0;
  for (let i = src.indexOf('{', start); i < src.length; i++) {
    if (src[i] === '{') depth++;
    else if (src[i] === '}' && --depth === 0) return src.slice(start, i + 1);
  }
}
const names = ['isNativeCanvasEnabled', 'selectNativeCanvasElements', 'serializeNativeAttachedStickers',
  'serializeNativeCanvasItem', 'serializeNativeCanvasConnections', 'getNativeCanvasPresence',
  'nativeCanvasSignature', 'mergeNativeCanvasTransform', 'handleNativeCanvasItemAction', 'openNativeCanvasPreview'];

function makeEnv({ flag = 'on', reported = [], elements, connections = {}, members = {} } = {}) {
  const clicks = [];
  const saves = [];
  const store = { mitrava_native_canvas: flag, scrap_reported_room: JSON.stringify(reported) };
  const domItems = {};
  const ScrapCanvas = {
    elements: elements || {
      p1: { type: 'photo', x: 10, y: 20, date: 'd', ownerId: 'me', fileId: 'f1',
        stickers: { s1: { type: 'text', text: '🔥', x: 5, y: -4, scale: 1.2 }, s2: { type: 'sticker', src: 'data:image/png;base64,AA', width: 50, height: 40 } } },
      v1: { type: 'voice', x: 300, y: 40, date: 'd', ownerId: 'other' },
      old: { type: 'text', text: 'x', x: 0, y: 0, date: 'other-day' }
    },
    connections, activeMembers: members, lastLocalEditTimes: {},
    renderOrUpdateElementDom() {}
  };
  const document = {
    querySelector(sel) {
      const m = /^#item_(\S+) (\S+)$/.exec(sel);
      if (!m || !ScrapCanvas.elements[m[1]]) return null;
      return { click: () => clicks.push([m[1], m[2]]) };
    },
    getElementById: id => domItems[id] || null
  };
  const window = { ScrapCanvas, ScrapFirebase: { userId: 'me' } };
  const ScrapFirebase = { userId: 'me', async saveElement(r, id, data) { saves.push({ id, data }); } };
  window.ScrapFirebase = ScrapFirebase;
  const localStorage = { getItem: k => (k in store ? store[k] : null) };
  const body = names.map(extract).join(',\n');
  const app = new Function('window', 'document', 'localStorage', 'ScrapCanvas', 'ScrapFirebase', 'CSS', 'console',
    `return {nativeCanvasElementTypes: ['photo','text','sticker','doodle','container','voice','music','video'], ${body}};`)(
    window, document, localStorage, ScrapCanvas, ScrapFirebase, { escape: s => s }, { warn() {}, error() {} });
  let decrypts = 0;
  Object.assign(app, { currentRoomId: 'room', currentDate: 'd', activeScreen: 'screen-canvas',
    createNativeScrapbookImage: async () => { decrypts++; return 'data:image/jpeg;base64,BB'; } });
  return { app, window, ScrapCanvas, clicks, saves, decrypts: () => decrypts };
}

test('element selection filters date, type, flagged and locally reported items', () => {
  const { app, ScrapCanvas } = makeEnv({ reported: ['v1'] });
  ScrapCanvas.elements.f = { type: 'text', date: 'd', flagged: true };
  ScrapCanvas.elements.r = { type: 'recovery_request', date: 'd' };
  assert.deepEqual(app.selectNativeCanvasElements(ScrapCanvas.elements, 'd').map(([id]) => id), ['p1']);
});

test('attached stickers serialize with safe image data only', () => {
  const { app } = makeEnv();
  const out = app.serializeNativeAttachedStickers({
    a: { type: 'text', text: '🔥', x: 5, y: -4, scale: 1.2 },
    b: { type: 'sticker', src: 'https://evil/x.png' },
    c: { type: 'sticker', src: 'data:image/png;base64,AA', width: 50, height: 40 },
    d: null
  });
  assert.equal(out.length, 3);
  assert.deepEqual([out[0].type, out[0].text, out[0].x, out[0].y, out[0].scale], ['text', '🔥', 5, -4, 1.2]);
  assert.equal(out[1].image, '');
  assert.equal(out[2].image, 'data:image/png;base64,AA');
  assert.deepEqual([out[2].width, out[2].height], [50, 40]);
});

test('item serialization includes stickers and ownership; photo decrypts are cached', async () => {
  const env = makeEnv();
  const cache = new Map();
  const item = await env.app.serializeNativeCanvasItem('p1', env.ScrapCanvas.elements.p1, 'me', cache);
  assert.equal(item.owned, true);
  assert.equal(item.stickers.length, 2);
  assert.equal(item.image, 'data:image/jpeg;base64,BB');
  await env.app.serializeNativeCanvasItem('p1', env.ScrapCanvas.elements.p1, 'me', cache);
  assert.equal(env.decrypts(), 1);
  const voice = await env.app.serializeNativeCanvasItem('v1', env.ScrapCanvas.elements.v1, 'me', cache);
  assert.equal(voice.owned, false);
  assert.deepEqual(voice.stickers, []);
});

test('connections keep zero control offsets and default missing ones', () => {
  const { app } = makeEnv();
  const [c] = app.serializeNativeCanvasConnections({ a: { from: 'p1', to: 'v1', date: 'd', ctrl1OffsetX: 0 }, b: { date: 'x' } }, 'd');
  assert.deepEqual([c.ctrl1OffsetX, c.ctrl1OffsetY, c.ctrl2OffsetX, c.theme], [0, 50, 30, 'neon']);
});

test('presence excludes self and stale members', () => {
  const { app } = makeEnv();
  const now = 100000;
  const out = app.getNativeCanvasPresence({ me: { userName: 'Me', updatedAt: now }, a: { userName: 'Asha', updatedAt: now - 1000 },
    b: { userName: 'Old', updatedAt: now - 60000 } }, 'me', now);
  assert.deepEqual(out, ['Asha']);
});

test('signature changes on remote transform, sticker attach, presence; not on identical state', () => {
  const { app, ScrapCanvas } = makeEnv();
  const sig = () => app.nativeCanvasSignature(app.selectNativeCanvasElements(ScrapCanvas.elements, 'd'), [], ['A']);
  const a = sig();
  assert.equal(sig(), a);
  ScrapCanvas.elements.p1.x = 99;
  const b = sig();
  assert.notEqual(b, a);
  ScrapCanvas.elements.p1.stickers.s3 = { type: 'text', text: '!' };
  assert.notEqual(sig(), b);
  assert.notEqual(app.nativeCanvasSignature([], [], ['A']), app.nativeCanvasSignature([], [], ['B']));
});

test('transform merge preserves concurrent remote fields, clamps scale, refuses resurrection', () => {
  const { app } = makeEnv();
  const merged = app.mergeNativeCanvasTransform({ type: 'photo', caption: 'remote edit', x: 0 }, { x: 10.6, y: 3.2, scale: 9, rotation: 15 });
  assert.deepEqual(merged, { type: 'photo', caption: 'remote edit', x: 11, y: 3, scale: 4, rotation: 15 });
  assert.equal(app.mergeNativeCanvasTransform(undefined, { x: 1, y: 1, scale: 1, rotation: 0 }), null);
});

test('item actions route to existing web handlers only for valid items', () => {
  const { app, clicks } = makeEnv();
  assert.equal(app.handleNativeCanvasItemAction('p1', 'delete'), true);
  assert.equal(app.handleNativeCanvasItemAction('p1', 'react'), true);
  assert.equal(app.handleNativeCanvasItemAction('v1', 'report'), true);
  assert.equal(app.handleNativeCanvasItemAction('v1', 'play'), true);
  assert.equal(app.handleNativeCanvasItemAction('p1', 'play'), false);
  assert.equal(app.handleNativeCanvasItemAction('gone', 'delete'), false);
  assert.equal(app.handleNativeCanvasItemAction('p1', 'format-disk'), false);
  assert.deepEqual(clicks, [['p1', '.delete-trigger'], ['p1', '.reaction-trigger'], ['v1', '.report-trigger'], ['v1', '.voice-cassette']]);
});

test('preview end-to-end: actions, debounced transform save on close, deleted item not resurrected', async () => {
  const env = makeEnv();
  const listeners = {};
  let shown;
  env.window.Capacitor = { isNativePlatform: () => true, isPluginAvailable: n => n === 'NativeCanvasPreview',
    Plugins: { NativeCanvasPreview: {
      async addListener(name, cb) { listeners[name] = cb; return { remove() { delete listeners[name]; } }; },
      async show(payload) {
        shown = payload;
        listeners.canvasItemAction({ id: 'p1', action: 'react' });
        listeners.canvasTransform({ id: 'p1', x: 50, y: 60, scale: 1.5, rotation: 10 });
        env.ScrapCanvas.elements.p1.caption = 'remote';
        listeners.canvasTransform({ id: 'v1', x: 1, y: 1, scale: 1, rotation: 0 });
        delete env.ScrapCanvas.elements.v1;
        return { action: 'close' };
      }
    } } };
  assert.equal(await env.app.openNativeCanvasPreview(), true);
  assert.deepEqual(shown.items.map(i => i.id), ['p1', 'v1']);
  assert.deepEqual(env.clicks, [['p1', '.reaction-trigger']]);
  assert.deepEqual(env.saves.map(s => s.id), ['p1']);
  assert.equal(env.saves[0].data.caption, 'remote');
  assert.equal(env.saves[0].data.x, 50);
  assert.deepEqual(Object.keys(listeners), []);
});

test('preview is not shown when opt-in is off', async () => {
  const env = makeEnv({ flag: null });
  env.window.Capacitor = { isNativePlatform: () => true, isPluginAvailable: () => true,
    Plugins: { NativeCanvasPreview: { show() { throw new Error('should not open'); } } } };
  assert.equal(await env.app.openNativeCanvasPreview(), false);
});
