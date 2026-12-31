const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const kt = fs.readFileSync(
  path.join(__dirname, '..', 'android', 'app', 'src', 'debug', 'java', 'com', 'memories', 'scrap', 'nativeui', 'NativeTransferPlugin.kt'),
  'utf8'
);

test('NativeTransferPlugin exposes upload, download, and handleOnDestroy', () => {
  assert.match(kt, /@CapacitorPlugin\(name = "NativeTransfer"\)/);
  assert.match(kt, /@PluginMethod\s+fun upload\(call: PluginCall\)/);
  assert.match(kt, /@PluginMethod\s+fun download\(call: PluginCall\)/);
  assert.match(kt, /override fun handleOnDestroy\(\)/);
});

test('NativeMigrationRegistration registers NativeTransferPlugin in debug', () => {
  const reg = fs.readFileSync(
    path.join(__dirname, '..', 'android', 'app', 'src', 'debug', 'java', 'com', 'memories', 'scrap', 'NativeMigrationRegistration.java'),
    'utf8'
  );
  assert.match(reg, /NativeTransferPlugin\.class/);
});
