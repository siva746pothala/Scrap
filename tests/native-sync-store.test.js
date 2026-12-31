const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const src = fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'pocketbase.js'), 'utf8');
function extractMethod(name) {
  const start = src.indexOf(`  ${name}(`);
  assert.ok(start >= 0, `${name} not found`);
  let depth = 0;
  for (let i = src.indexOf('{', start); i < src.length; i++) {
    if (src[i] === '{') depth++;
    else if (src[i] === '}' && --depth === 0) return src.slice(start, i + 1);
  }
  throw new Error('unbalanced');
}

test('syncToNativeStore forwards writes when NativeSyncStore is available', async () => {
  const calls = [];
  const window = {
    Capacitor: {
      isNativePlatform: () => true,
      isPluginAvailable: name => name === 'NativeSyncStore',
      Plugins: { NativeSyncStore: { async putRoomData(req) { calls.push(req); return { saved: true }; } } }
    }
  };
  const pb = new Function('window', `return {${extractMethod('syncToNativeStore')}};`)(window);
  assert.equal(pb.syncToNativeStore('scrap_local_elements_r1', '{"a":1}'), true);
  assert.deepEqual(calls, [{ key: 'scrap_local_elements_r1', value: '{"a":1}' }]);
});

test('syncToNativeStore returns false when plugin is unavailable', () => {
  const pb = new Function('window', `return {${extractMethod('syncToNativeStore')}};`)({ Capacitor: null });
  assert.equal(pb.syncToNativeStore('k', 'v'), false);
});
