const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const appSource = fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'app.js'), 'utf8');

function deferred() {
  let resolve;
  const promise = new Promise(r => { resolve = r; });
  return { promise, resolve };
}

function creatorHarness() {
  const elements = {};
  function element() {
    const listeners = {};
    return {
      listeners, disabled: false, checked: false, textContent: '',
      classList: { add() {}, remove() {} },
      addEventListener(name, handler) { listeners[name] = handler; },
      click() { if (!this.disabled && listeners.click) return listeners.click({ target: this }); }
    };
  }
  for (const id of ['sticker-creator-canvas', 'btn-save-custom-sticker', 'custom-sticker-status',
    'check-sticker-outline', 'input-sticker-file', 'btn-trigger-custom-sticker',
    'btn-retry-custom-sticker', 'modal-emoji-picker', 'modal-sticker-creator',
    'btn-close-sticker-creator', 'canvas-bottom-bar']) {
    elements[id] = element();
  }
  elements['sticker-creator-canvas'].toDataURL = () => 'data:image/webp;cutout';
  const requests = [];
  const saved = [];
  const window = {
    innerWidth: 800, innerHeight: 600,
    Capacitor: { isNativePlatform: () => true, Plugins: { StickerPlugin: {
      createSticker() { const request = deferred(); requests.push(request); return request.promise; }
    } } },
    ScrapCrypto: { encryptText: async data => `encrypted:${data}` }
  };
  const app = {
    currentRoomId: 'room', currentDate: '2026-01-01',
    renderCustomSticker(image, canvas) { canvas.width = 100; canvas.height = 50; },
    segmentStickerFallback(image) {
      if (image.src === 'bad') throw new Error('Use a photo with a simple background.');
      return image;
    }
  };
  const context = vm.createContext({
    window, document: { getElementById: id => elements[id] },
    console: { warn() {}, error() {} },
    FileReader: class {
      readAsDataURL(file) { queueMicrotask(() => this.onload({ target: { result: file.source } })); }
    },
    Image: class {
      set src(value) { this._src = value; queueMicrotask(() => this.onload()); }
      get src() { return this._src; }
    },
    ScrapCanvas: { zoom: 1, workspaceEl: null, getMaxZIndex: () => 1 },
    ScrapRecovery: { getRoomKey: async () => 'key' },
    ScrapCrypto: window.ScrapCrypto,
    ScrapFirebase: { saveElement: async (...args) => saved.push(args) },
    app
  });
  const start = appSource.indexOf('    // Custom Sticker Creator Logic');
  const end = appSource.indexOf("    document.getElementById('btn-capture-back')", start);
  assert.ok(start >= 0 && end > start);
  vm.runInContext(`(function () {\n${appSource.slice(start, end)}\n}).call(app);`, context);
  const select = source => elements['input-sticker-file'].listeners.change({
    target: { files: [{ source }], value: 'selected' }
  });
  return { elements, requests, saved, select };
}

const flush = () => new Promise(resolve => setImmediate(resolve));

test('custom sticker waits for its own cutout and ignores a cancelled result', async () => {
  const { elements, requests, saved, select } = creatorHarness();
  select('first');
  await flush();
  assert.equal(elements['btn-save-custom-sticker'].disabled, true);
  elements['btn-close-sticker-creator'].click();
  select('second');
  await flush();
  requests[0].resolve({ stickerBase64: 'old-cutout' });
  await flush();
  assert.equal(elements['btn-save-custom-sticker'].disabled, true);
  requests[1].resolve({ stickerBase64: 'new-cutout' });
  await flush();
  assert.equal(elements['btn-save-custom-sticker'].disabled, false);
  await elements['btn-save-custom-sticker'].click();
  assert.equal(saved.length, 1);
  assert.equal(saved[0][0], 'room');
  assert.equal(saved[0][2].type, 'sticker');
  assert.equal(saved[0][2].src, 'data:image/webp;cutout');
  assert.equal(saved[0][2].encryptedSrc, 'encrypted:data:image/webp;cutout');
  assert.equal(saved[0][2].width, 200);
  assert.equal(saved[0][2].height, 100);
});

test('failed cutout clears the previous preview and cannot be saved', async () => {
  const { elements, requests, saved, select } = creatorHarness();
  select('first');
  await flush();
  requests[0].resolve({ stickerBase64: 'cutout' });
  await flush();
  assert.equal(elements['btn-save-custom-sticker'].disabled, false);
  select('bad');
  await flush();
  requests[1].resolve(null);
  await flush();
  assert.equal(elements['btn-save-custom-sticker'].disabled, true);
  assert.equal(elements['sticker-creator-canvas'].width, 1);
  assert.match(elements['custom-sticker-status'].textContent, /simple background/);
  elements['btn-save-custom-sticker'].click();
  assert.equal(saved.length, 0);
});

test('native segmentation failure uses the local simple-background fallback', async () => {
  const { elements, requests, saved, select } = creatorHarness();
  select('simple');
  await flush();
  requests[0].resolve(null);
  await flush();
  assert.equal(elements['btn-save-custom-sticker'].disabled, false);
  assert.match(elements['custom-sticker-status'].textContent, /simple-background mode/);
  await elements['btn-save-custom-sticker'].click();
  assert.equal(saved.length, 1);
});

test('fallback preserves transparent subjects and removes only connected simple backgrounds', () => {
  const window = { addEventListener() {} };
  const document = {
    readyState: 'loading', addEventListener() {},
    createElement() {
      const canvas = {
        getContext() {
          return {
            drawImage(image) { canvas.pixels = new Uint8ClampedArray(image.pixels); },
            getImageData() { return { data: canvas.pixels }; },
            putImageData(data) { canvas.pixels = data.data; }
          };
        }
      };
      return canvas;
    }
  };
  const context = vm.createContext({
    window, document, PocketBase: function () {},
    console: { log() {}, debug() {}, info() {}, warn() {}, error() {} }
  });
  vm.runInContext(appSource + '\nwindow.testApp = ScrapApp;', context);
  function image(background) {
    const pixels = new Uint8ClampedArray(10 * 10 * 4);
    for (let i = 0; i < pixels.length; i += 4) pixels.set(background, i);
    for (let y = 2; y < 8; y++) for (let x = 2; x < 8; x++) {
      pixels.set([200, 30, 30, 255], (y * 10 + x) * 4);
    }
    pixels.set([255, 255, 255, 255], (5 * 10 + 5) * 4);
    return { width: 10, height: 10, pixels };
  }
  const cutout = window.testApp.segmentStickerFallback(image([255, 255, 255, 255]));
  assert.equal(cutout.pixels[3], 0);
  assert.deepEqual(Array.from(cutout.pixels.slice(220, 224)), [255, 255, 255, 255]);
  const transparent = window.testApp.segmentStickerFallback(image([0, 0, 0, 0]));
  assert.equal(transparent.pixels[3], 0);
  const complex = image([255, 255, 255, 255]);
  complex.pixels.set([0, 0, 255, 255], 0);
  assert.throws(() => window.testApp.segmentStickerFallback(complex), /simple background/);
  const empty = image([255, 255, 255, 255]);
  for (let i = 0; i < empty.pixels.length; i += 4) empty.pixels.set([255, 255, 255, 255], i);
  assert.throws(() => window.testApp.segmentStickerFallback(empty), /Could not isolate/);
  const translucentPhoto = image([255, 255, 255, 204]);
  assert.throws(() => window.testApp.renderCustomSticker(translucentPhoto, {}, false), /Could not isolate/);
});

test('custom data URLs bypass white removal while built-in stickers retain it', async () => {
  const pixels = new Uint8ClampedArray([255, 255, 255, 255, 200, 30, 30, 255]);
  const window = {};
  const document = {
    addEventListener() {},
    createElement() {
      return {
        getContext: () => ({
          drawImage() {},
          getImageData: () => ({ data: pixels }),
          putImageData() {}
        }),
        toDataURL: () => 'processed'
      };
    }
  };
  const context = vm.createContext({
    window, document,
    Image: class {
      constructor() { this.width = 2; this.height = 1; }
      set src(value) { queueMicrotask(() => this.onload()); }
    }
  });
  const source = fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'canvas.js'), 'utf8');
  vm.runInContext(source, context);
  const process = src => new Promise(resolve => window.ScrapCanvas.getTransparentSticker(src, resolve));
  assert.equal(await process('data:image/webp;white-subject'), 'data:image/webp;white-subject');
  assert.equal(pixels[3], 255);
  assert.equal(await process('assets/stickers/builtin.webp'), 'processed');
  assert.equal(pixels[3], 0);
  assert.equal(pixels[7], 255);
});
