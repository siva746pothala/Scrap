const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const kt = fs.readFileSync(
  path.join(__dirname, '..', 'android', 'app', 'src', 'debug', 'java', 'com', 'memories', 'scrap', 'nativeui', 'NativeCryptoPlugin.kt'),
  'utf8'
);

test('NativeCryptoPlugin exposes deriveKey, encrypt, decrypt, and handleOnDestroy', () => {
  assert.match(kt, /@CapacitorPlugin\(name = "NativeCrypto"\)/);
  assert.match(kt, /@PluginMethod\s+fun deriveKey\(call: PluginCall\)/);
  assert.match(kt, /@PluginMethod\s+fun encrypt\(call: PluginCall\)/);
  assert.match(kt, /@PluginMethod\s+fun decrypt\(call: PluginCall\)/);
  assert.match(kt, /AES\/GCM\/NoPadding/);
  assert.match(kt, /override fun handleOnDestroy\(\)/);
});

test('NativeMigrationRegistration registers NativeCryptoPlugin in debug', () => {
  const reg = fs.readFileSync(
    path.join(__dirname, '..', 'android', 'app', 'src', 'debug', 'java', 'com', 'memories', 'scrap', 'NativeMigrationRegistration.java'),
    'utf8'
  );
  assert.match(reg, /NativeCryptoPlugin\.class/);
});
