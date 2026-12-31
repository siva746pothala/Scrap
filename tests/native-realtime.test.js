const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const kt = fs.readFileSync(
  path.join(__dirname, '..', 'android', 'app', 'src', 'debug', 'java', 'com', 'memories', 'scrap', 'nativeui', 'NativeRealtimePlugin.kt'),
  'utf8'
);

test('NativeRealtimePlugin exposes connect, disconnect, and handleOnDestroy', () => {
  assert.match(kt, /@CapacitorPlugin\(name = "NativeRealtime"\)/);
  assert.match(kt, /@PluginMethod\s+fun connect\(call: PluginCall\)/);
  assert.match(kt, /@PluginMethod\s+fun disconnect\(call: PluginCall\)/);
  assert.match(kt, /notifyListeners\(\s*"realtimeEvent"/);
  assert.match(kt, /override fun handleOnDestroy\(\)/);
});

test('NativeMigrationRegistration registers NativeRealtimePlugin in debug', () => {
  const reg = fs.readFileSync(
    path.join(__dirname, '..', 'android', 'app', 'src', 'debug', 'java', 'com', 'memories', 'scrap', 'NativeMigrationRegistration.java'),
    'utf8'
  );
  assert.match(reg, /NativeRealtimePlugin\.class/);
});
