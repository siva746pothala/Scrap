const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const appSource = fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'app.js'), 'utf8');

function loadMethod(name, context = {}) {
  return loadMethodFrom(appSource, name, context);
}

function loadMethodFrom(source, name, context = {}) {
  const marker = `  async ${name}(`;
  const start = source.indexOf(marker);
  assert.ok(start >= 0, `Could not find ${name}`);
  const next = source.slice(start + marker.length).search(/\n  (?:async )?[A-Za-z_$][\w$]*\(/);
  const end = next < 0 ? source.length : start + marker.length + next;
  vm.runInContext(`method = ({ ${source.slice(start, end)} });`, vm.createContext(context));
  return context.method[name];
}

test('native canvas controls route events through existing canvas handlers', async () => {
  let actionListener;
  const clicks = [];
  const buttons = new Map(['camera', 'scrapbook'].map(name => {
    const id = name === 'camera' ? 'tool-camera' : 'btn-room-scrapbook';
    return [id, {
      disabled: false,
      classList: { contains: () => false },
      click: () => clicks.push(name)
    }];
  }));
  const plugin = {
    async addListener(name, callback) {
      assert.equal(name, 'canvasAction');
      actionListener = callback;
      return { remove() {} };
    },
    async show() {
      actionListener({ action: 'camera' });
      actionListener({ action: 'scrapbook' });
      return { action: 'close' };
    }
  };
  const body = { classList: { add() {}, remove() {} } };
  const context = {
    window: {
      Capacitor: {
        isNativePlatform: () => true,
        isPluginAvailable: name => name === 'NativeCanvasControls',
        Plugins: { NativeCanvasControls: plugin }
      },
      ScrapFirebase: { userId: 'user' }
    },
    document: { body, getElementById: id => buttons.get(id) || {
      disabled: false, classList: { contains: () => true }, click() {}
    } },
    localStorage: { getItem: () => 'false' },
    console: { error() {}, warn() {} }
  };
  const method = loadMethod('openNativeCanvasControls', context);
  const app = {
    activeScreen: 'screen-canvas',
    currentRoomId: 'room',
    currentRoomTitle: 'Weekend',
    currentDate: '2026-12-28',
    getSavedTheme: () => 'dark',
    isNativeCanvasEnabled: () => true
  };
  assert.equal(await method.call(app), true);
  assert.deepEqual(clicks, ['camera', 'scrapbook']);
});

test('native scrapbook uses decrypted previews and preserves filter paging', async () => {
  const requests = [];
  const plugin = {
    async show(request) {
      requests.push(request);
      if (requests.length === 1) return { action: 'next' };
      if (requests.length === 2) return { action: 'filter', year: '2025', month: '01' };
      return { action: 'close' };
    }
  };
  const selectors = {
    'scrapbook-filter-year': { value: '2026' },
    'scrapbook-filter-month': { value: '12' }
  };
  const photos = Object.fromEntries(
    Array.from({ length: 6 }, (_, index) => [
      `photo-${index}`,
      { type: 'photo', date: index < 5 ? '2026-12-01' : '2025-01-01', polaroidText: `Memory ${index}` }
    ])
  );
  const context = {
    window: {
      Capacitor: {
        isNativePlatform: () => true,
        isPluginAvailable: name => name === 'NativeScrapbook',
        Plugins: { NativeScrapbook: plugin }
      },
      ScrapFirebase: { userId: 'user', elements: photos }
    },
    ScrapFirebase: { userId: 'user', elements: photos },
    document: { getElementById: id => selectors[id] },
    console: { error() {}, warn() {} }
  };
  const method = loadMethod('openNativeScrapbook', context);
  const app = {
    activeScreen: 'screen-canvas',
    currentRoomId: 'room',
    currentDate: '2026-12-28',
    currentRoomTitle: 'Weekend',
    getSavedTheme: () => 'dark',
    async createNativeScrapbookImage(item) { return `data:image/jpeg;base64,${item.id}`; }
  };
  assert.equal(await method.call(app), true);
  assert.equal(requests.length, 3);
  assert.equal(requests[0].page, 0);
  assert.equal(requests[0].pages, 2);
  assert.equal(requests[1].page, 1);
  assert.equal(requests[2].year, '2025');
  assert.equal(requests[2].month, '01');
});

test('native photo editor carries the selected URI and falls back safely', async () => {
  const calls = [];
  const plugin = {
    async show(request) {
      calls.push(request);
      return { action: 'legacy' };
    }
  };
  const context = {
    window: {
      Capacitor: {
        isNativePlatform: () => true,
        isPluginAvailable: name => name === 'NativePhotoEditor',
        Plugins: { NativePhotoEditor: plugin }
      },
      ScrapFirebase: { userId: 'user' }
    },
    console: { error() {} }
  };
  const method = loadMethod('showNativePhotoEditor', context);
  const app = {
    currentRoomId: 'room',
    currentDate: '2026-12-28',
    getSavedTheme: () => 'light'
  };
  const file = { _nativePath: 'content://media/external/images/1' };
  assert.equal(await method.call(app, file), false);
  assert.equal(calls[0].photo, file._nativePath);
  assert.equal(calls[0].light, true);
  assert.equal(app.isOpeningNativePhotoEditor, false);
});

test('native text editor preserves stale-context cancellation', async () => {
  const plugin = {
    async show() {
      return { action: 'save', text: '  Shared text  ' };
    }
  };
  const context = {
    window: {
      Capacitor: {
        isNativePlatform: () => true,
        isPluginAvailable: name => name === 'NativeTextEditor',
        Plugins: { NativeTextEditor: plugin }
      },
      ScrapFirebase: { userId: 'user' },
      ScrapDialog: { prompt: async () => 'fallback' }
    },
    console: { error() {} }
  };
  const method = loadMethod('openNativeTextEditor', context);
  const app = {
    currentRoomId: 'room',
    currentDate: '2026-12-28',
    getSavedTheme: () => 'dark'
  };
  assert.equal(await method.call(app), 'Shared text');
  plugin.show = async () => {
    app.currentRoomId = 'other';
    return { action: 'save', text: 'stale' };
  };
  assert.equal(await method.call(app), null);
});

test('native media viewer pages decrypted photos and ignores complex attachments', async () => {
  const canvasSource = fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'canvas.js'), 'utf8');
  const requests = [];
  const plugin = {
    async show(request) {
      requests.push(request);
      return requests.length === 1 ? { action: 'next' } : { action: 'close' };
    }
  };
  const context = {
    window: {
      Capacitor: {
        isNativePlatform: () => true,
        isPluginAvailable: name => name === 'NativeMediaViewer',
        Plugins: { NativeMediaViewer: plugin }
      },
      ScrapFirebase: { userId: 'user' },
      ScrapApp: {
        activeScreen: 'screen-canvas',
        currentRoomId: 'room',
        getSavedTheme: () => 'dark',
        async createNativeScrapbookImage(item) {
          return `data:image/jpeg;base64,${item.id}`;
        }
      }
    },
    ScrapFirebase: { userId: 'user' },
    console: { error() {} }
  };
  const method = loadMethodFrom(canvasSource, 'openNativeMediaViewer', context);
  const app = {};
  assert.equal(await method.call(app, [{ id: 'one' }, { id: 'two' }]), true);
  assert.equal(requests.length, 2);
  assert.equal(requests[1].index, 1);
  assert.equal(await method.call(app, [{ id: 'complex', stickers: { one: {} } }]), false);
});

test('native photo styles save through the existing shared element path', async () => {
  const canvasSource = fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'canvas.js'), 'utf8');
  const saved = [];
  const context = {
    window: {
      Capacitor: {
        isNativePlatform: () => true,
        isPluginAvailable: name => name === 'NativePhotoStyle',
        Plugins: { NativePhotoStyle: {
          async show(request) {
            assert.equal(request.title, 'Choose Photo Filter');
            return { action: 'select', index: 1 };
          }
        } }
      },
      ScrapFirebase: { roomId: 'room', userId: 'user' },
      ScrapApp: {
        currentRoomId: 'room',
        getSavedTheme: () => 'light'
      }
    },
    ScrapFirebase: {
      roomId: 'room',
      userId: 'user',
      async saveElement(...args) { saved.push(args); }
    },
    console: { error() {} }
  };
  const method = loadMethodFrom(canvasSource, 'openNativePhotoStylePicker', context);
  const rendered = [];
  const app = {
    elements: { photo: { type: 'photo', filterStyle: 'none', caption: '' } },
    lastLocalEditTimes: {},
    renderOrUpdateElementDom(...args) { rendered.push(args); }
  };
  const options = [
    { key: 'none', emoji: '📷', label: 'None' },
    { key: 'vintage', emoji: '🎞️', label: 'Vintage' }
  ];
  assert.equal(await method.call(app, 'photo', 'filterStyle', options, 'none', 'Choose Photo Filter'), true);
  assert.equal(saved.length, 1);
  assert.equal(saved[0][2].filterStyle, 'vintage');
  assert.equal(rendered.length, 1);
});
