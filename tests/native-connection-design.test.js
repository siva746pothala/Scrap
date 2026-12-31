const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const src = fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'app.js'), 'utf8');
function extract(name) {
  let start = src.indexOf(`  async ${name}(`);
  if (start < 0) start = src.indexOf(`  ${name}(`);
  assert.ok(start >= 0, name);
  let depth = 0;
  for (let i = src.indexOf('{', start); i < src.length; i++) {
    if (src[i] === '{') depth++;
    else if (src[i] === '}' && --depth === 0) return src.slice(start, i + 1);
  }
}

function build({ flag = 'on', result, conn, saveFails = false, onShow } = {}) {
  const saves = [];
  let renders = 0;
  const connection = conn || { from: 'a', to: 'b', theme: 'streetlight', label: 'Streetlight', ctrl1OffsetX: 10 };
  const canvas = {
    elements: { a: { x: 0, y: 0 }, b: { x: 400, y: 100 } },
    connections: { c1: connection },
    renderConnections() { renders++; }
  };
  const requests = [];
  const plugin = { async show(req) { requests.push(req); if (onShow) onShow(canvas); return result; } };
  const el = { classList: { add() {}, remove() {} } };
  const window = {
    Capacitor: { isNativePlatform: () => true, isPluginAvailable: n => n === 'NativeConnectionDesign',
      Plugins: { NativeConnectionDesign: plugin } },
    ScrapCanvas: canvas, ScrapFirebase: { userId: 'u' }
  };
  const ScrapFirebase = { userId: 'u', async saveConnection(room, id, data) {
    if (saveFails) throw new Error('offline'); saves.push({ room, id, data: { ...data } }); } };
  window.ScrapFirebase = ScrapFirebase;
  const document = { getElementById: id => (id.startsWith('item_') ? { clientWidth: 100, clientHeight: 120 } : el) };
  const body = ['isNativeCanvasEnabled', 'getConnectionDesignGeometry', 'openNativeConnectionDesign'].map(extract).join(',\n');
  const app = new Function('window', 'document', 'localStorage', 'ScrapFirebase', 'console', `return {${body}};`)(
    window, document, { getItem: () => flag }, ScrapFirebase, { error() {} });
  Object.assign(app, { activeScreen: 'screen-canvas', currentRoomId: 'r', getSavedTheme: () => 'dark' });
  return { app, saves, requests, canvas, renders: () => renders };
}

const saved = { action: 'save', offsetStartX: 5, offsetStartY: -5, offsetEndX: 0, offsetEndY: 0,
  ctrl1OffsetX: -40, ctrl1OffsetY: 80, ctrl2OffsetX: 40, ctrl2OffsetY: 80 };

test('geometry mirrors canvas defaults and element centers', () => {
  const { app, canvas } = build();
  const g = app.getConnectionDesignGeometry(canvas.connections.c1, canvas.elements, () => ({ width: 100, height: 120 }));
  assert.deepEqual([g.fromX, g.fromY, g.toX, g.toY], [50, 60, 450, 160]);
  assert.equal(g.ctrl1OffsetX, 10);
  assert.deepEqual([g.ctrl1OffsetY, g.ctrl2OffsetX, g.ctrl2OffsetY, g.offsetStartX], [50, 30, 50, 0]);
  assert.equal(app.getConnectionDesignGeometry({ from: 'x', to: 'b' }, canvas.elements, () => null), null);
});

test('designer is skipped unless native canvas is opted in', async () => {
  const { app, requests } = build({ flag: null, result: saved });
  assert.equal(await app.openNativeConnectionDesign('c1'), false);
  assert.equal(requests.length, 0);
});

test('non-streetlight connections use the existing designer', async () => {
  const { app } = build({ result: saved, conn: { from: 'a', to: 'b', theme: 'neon' } });
  assert.equal(await app.openNativeConnectionDesign('c1'), false);
});

test('save merges offsets onto the latest connection and re-renders', async () => {
  const ctx = build({ result: saved });
  assert.equal(await ctx.app.openNativeConnectionDesign('c1'), true);
  assert.equal(ctx.saves.length, 1);
  assert.equal(ctx.saves[0].data.label, 'Streetlight');
  assert.equal(ctx.saves[0].data.ctrl1OffsetY, 80);
  assert.equal(ctx.canvas.connections.c1.offsetStartX, 5);
  assert.equal(ctx.renders(), 1);
});

test('invalid offsets and save failures fall back without mutating local state', async () => {
  const bad = build({ result: { ...saved, ctrl1OffsetX: 1.5 } });
  assert.equal(await bad.app.openNativeConnectionDesign('c1'), false);
  assert.equal(bad.saves.length, 0);
  const offline = build({ result: saved, saveFails: true });
  assert.equal(await offline.app.openNativeConnectionDesign('c1'), false);
  assert.equal(offline.canvas.connections.c1.offsetStartX, undefined);
});

test('close and legacy actions do not save; deleted connection during edit is not resurrected', async () => {
  assert.equal(await build({ result: { action: 'close' } }).app.openNativeConnectionDesign('c1'), true);
  assert.equal(await build({ result: { action: 'legacy' } }).app.openNativeConnectionDesign('c1'), false);
  const ctx = build({ result: saved, onShow: canvas => { delete canvas.connections.c1; } });
  assert.equal(await ctx.app.openNativeConnectionDesign('c1'), true);
  assert.equal(ctx.saves.length, 0);
  assert.equal(ctx.canvas.connections.c1, undefined);
});
