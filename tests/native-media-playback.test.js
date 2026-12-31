const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const src = fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'canvas.js'), 'utf8');
function extractMethod(name) {
  const start = src.indexOf(`  async ${name}(`);
  assert.ok(start >= 0, `${name} not found`);
  let depth = 0;
  for (let i = src.indexOf('{', start); i < src.length; i++) {
    if (src[i] === '{') depth++;
    else if (src[i] === '}' && --depth === 0) return src.slice(start, i + 1);
  }
  throw new Error('unbalanced');
}

function makePlayer(plugin, light = false) {
  const window = {
    Capacitor: plugin ? {
      isNativePlatform: () => true,
      isPluginAvailable: name => name === 'NativeMediaPlayback',
      Plugins: { NativeMediaPlayback: plugin }
    } : null,
    ScrapApp: { getSavedTheme: () => (light ? 'light' : 'dark') }
  };
  const fn = new Function('window', 'btoa', 'console', `return {${extractMethod('openNativeMediaPlayback')}};`);
  return fn(window, str => Buffer.from(str, 'binary').toString('base64'), { warn() {} });
}

test('audio playback encodes base64 dataUrl and resolves on ended/close', async () => {
  const calls = [];
  const canvas = makePlayer({
    async playAudio(req) { calls.push(req); return { action: 'ended' }; }
  }, true);
  const ok = await canvas.openNativeMediaPlayback('audio', new Uint8Array([1, 2, 3]), 'audio/mp4', 'Hello');
  assert.equal(ok, true);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].dataUrl, 'data:audio/mp4;base64,AQID');
  assert.equal(calls[0].title, 'Hello');
  assert.equal(calls[0].light, true);
});

test('video playback uses playVideo and falls back on error/rejection', async () => {
  const calls = [];
  const okCanvas = makePlayer({
    async playVideo(req) { calls.push(req); return { action: 'close' }; }
  });
  assert.equal(await okCanvas.openNativeMediaPlayback('video', new Uint8Array([4, 5]), 'video/mp4', 'Clip'), true);
  assert.equal(calls[0].dataUrl, 'data:video/mp4;base64,BAU=');

  const errCanvas = makePlayer({
    async playVideo() { return { action: 'error' }; }
  });
  assert.equal(await errCanvas.openNativeMediaPlayback('video', new Uint8Array([4, 5]), 'video/mp4', 'Clip'), false);

  const throwCanvas = makePlayer({
    async playAudio() { throw new Error('native failed'); }
  });
  assert.equal(await throwCanvas.openNativeMediaPlayback('audio', new Uint8Array([1]), 'audio/mp4', 'A'), false);
});

test('returns false when plugin is unavailable or buffer is missing', async () => {
  const noPlugin = makePlayer(null);
  assert.equal(await noPlugin.openNativeMediaPlayback('audio', new Uint8Array([1]), 'audio/mp4', 'A'), false);
  const withPlugin = makePlayer({ async playAudio() { return { action: 'ended' }; } });
  assert.equal(await withPlugin.openNativeMediaPlayback('audio', null, 'audio/mp4', 'A'), false);
});
