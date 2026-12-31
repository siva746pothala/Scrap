const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function loadDialogs(show) {
  const errors = [];
  const modals = [];
  const window = {
    Capacitor: {
      isNativePlatform: () => true,
      isPluginAvailable: name => name === 'NativeDialog',
      Plugins: { NativeDialog: { show } }
    }
  };
  const document = {
    createElement() {
      const buttons = {};
      return {
        buttons,
        style: {},
        querySelector(selector) {
          if (!buttons[selector]) {
            buttons[selector] = { addEventListener(event, callback) { this[event] = callback; } };
          }
          return buttons[selector];
        },
        remove() {}
      };
    },
    body: { appendChild(modal) { modals.push(modal); } }
  };
  const context = vm.createContext({
    window, document,
    localStorage: { getItem: () => 'light' },
    console: { error: (...args) => errors.push(args) }
  });
  vm.runInContext(fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'dialog.js'), 'utf8'), context);
  return { dialog: window.ScrapDialog, window, errors, modals };
}

test('native dialogs return existing alert, confirmation and option results', async () => {
  const requests = [];
  const { dialog } = loadDialogs(async request => {
    requests.push(request);
    if (request.kind === 'options') return { action: 'select', index: 1 };
    return { action: request.kind === 'confirm' ? 'cancel' : 'ok' };
  });
  assert.equal(await dialog.alert('Hello'), undefined);
  assert.equal(await dialog.confirm('Continue?'), false);
  assert.equal(await dialog.showOptions('Choose', ['First', 'Second']), 1);
  assert.equal(requests.length, 3);
  assert.equal(requests[0].light, true);
});

test('native prompts preserve input safety and cancellation', async () => {
  const requests = [];
  const { dialog, window } = loadDialogs(async request => {
    requests.push(request);
    if (request.kind === 'alert') return { action: 'ok' };
    return requests.filter(item => item.kind === 'prompt').length === 1
      ? { action: 'ok', value: 'blocked' }
      : { action: 'cancel' };
  });
  window.ScrapSafety = { checkTextSafety: value => value !== 'blocked' };
  assert.equal(await dialog.prompt('Name', 'initial'), null);
  assert.equal(requests.length, 3);
  assert.equal(requests[2].defaultValue, 'blocked');
});

test('simultaneous native dialogs are queued', async () => {
  const requests = [];
  let release;
  const firstResult = new Promise(resolve => { release = resolve; });
  const { dialog } = loadDialogs(request => {
    requests.push(request);
    return requests.length === 1 ? firstResult : Promise.resolve({ action: 'ok' });
  });
  const first = dialog.alert('First');
  const second = dialog.alert('Second');
  await Promise.resolve();
  assert.equal(requests.length, 1);
  release({ action: 'ok' });
  await Promise.all([first, second]);
  assert.equal(requests.length, 2);
});

test('native dialog failures are logged and use the existing dialog', async () => {
  const { dialog, errors, modals } = loadDialogs(async () => { throw new Error('unavailable'); });
  const pending = dialog.alert('Hello');
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(errors.length, 1);
  assert.equal(modals.length, 1);
  modals[0].buttons.button.click();
  await pending;
});
