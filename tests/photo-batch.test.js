const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function loadApp() {
  const progress = { classList: { add() {}, remove() {} }, textContent: '' };
  const window = { addEventListener() {} };
  const document = {
    readyState: 'loading',
    addEventListener() {},
    getElementById(id) { return id === 'photo-batch-progress' ? progress : null; }
  };
  const context = vm.createContext({
    window, document, console: { log() {}, debug() {}, info() {}, warn() {}, error() {} },
    PocketBase: function () {}, localStorage: { getItem() { return null; } },
    alert() {}, setTimeout, clearTimeout
  });
  vm.runInContext(fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'app.js'), 'utf8') +
    '\nwindow.testApp = ScrapApp;', context);
  return { app: window.testApp, context, progress };
}

function deferred() {
  let resolve;
  const promise = new Promise(r => { resolve = r; });
  return { promise, resolve };
}

test('native security details show the existing text and return to the space', async () => {
  const { app, context } = loadApp();
  app.getSavedTheme = () => 'cyberpunk';
  const calls = [];
  context.document.getElementById = id => id === 'security-key-hashes'
    ? { parentElement: { innerText: 'Existing verification details' } } : null;
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeSecurityDetails',
    Plugins: { NativeSecurityDetails: {
      show: async request => { calls.push(request.details); return { action: 'close' }; },
      dismiss: async () => {}
    } }
  };
  app.currentRoomId = 'room';
  app.activeScreen = 'screen-security';
  app.showScreen = screen => calls.push(screen);
  await app.openNativeSecurityDetails('room', 'user');
  assert.deepEqual(calls, ['Existing verification details', 'screen-canvas']);
  assert.equal(app.isOpeningNativeSecurity, false);
});

test('native security details do not navigate into a different space after closing', async () => {
  const { app, context } = loadApp();
  app.getSavedTheme = () => 'cyberpunk';
  const selection = deferred();
  let navigated = false;
  context.document.getElementById = () => ({ parentElement: { innerText: 'Details' } });
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: () => true,
    Plugins: { NativeSecurityDetails: { show: () => selection.promise, dismiss: async () => {} } }
  };
  app.currentRoomId = 'room-a';
  app.activeScreen = 'screen-security';
  app.showScreen = () => { navigated = true; };
  const pending = app.openNativeSecurityDetails('room-a', 'user');
  app.currentRoomId = 'room-b';
  selection.resolve({ action: 'close' });
  await pending;
  assert.equal(navigated, false);
});

test('native security details leave the original screen available on failure', async () => {
  const { app, context } = loadApp();
  app.getSavedTheme = () => 'cyberpunk';
  context.document.getElementById = () => ({ parentElement: { innerText: 'Details' } });
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: () => true,
    Plugins: { NativeSecurityDetails: {
      show: async () => { throw new Error('unavailable'); }, dismiss: async () => {}
    } }
  };
  app.activeScreen = 'screen-security';
  await app.openNativeSecurityDetails('room', 'user');
  assert.equal(app.activeScreen, 'screen-security');
  assert.equal(app.isOpeningNativeSecurity, false);
});

test('native member actions do not block a user after a room change during confirmation', async () => {
  const confirmation = deferred();
  let blocked = 0;
  const firebase = {
    roomId: 'room-a', userId: 'user',
    getBlockedUsers: () => [],
    toggleBlockUser: async () => { blocked++; }
  };
  const window = {
    ScrapFirebase: firebase,
    ScrapApp: { activeScreen: 'screen-canvas', currentRoomId: 'room-a' },
    ScrapDialog: { showOptions: async () => 0, confirm: () => confirmation.promise, alert: async () => {} }
  };
  const context = vm.createContext({
    window, ScrapFirebase: firebase, document: { addEventListener() {} },
    localStorage: { getItem: () => 'true' }, console
  });
  vm.runInContext(fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'canvas.js'), 'utf8'), context);
  const canvas = window.ScrapCanvas;
  canvas.updateActiveMembersListUI = () => {};
  const pending = canvas.openNativeMemberActions({ id: 'friend', name: 'Friend' }, true, false);
  await new Promise(resolve => setImmediate(resolve));
  window.ScrapApp.currentRoomId = 'room-b';
  firebase.roomId = 'room-b';
  confirmation.resolve(true);
  await pending;
  assert.equal(blocked, 0);
});

test('native member actions reject removal after ownership changes', async () => {
  const selection = deferred();
  let owner = true;
  let removed = 0;
  const alerts = [];
  const firebase = { roomId: 'room', userId: 'user', getBlockedUsers: () => [] };
  const window = {
    ScrapFirebase: firebase,
    ScrapApp: { activeScreen: 'screen-canvas', currentRoomId: 'room' },
    ScrapDialog: { showOptions: () => selection.promise, alert: async message => alerts.push(message) }
  };
  const context = vm.createContext({
    window, ScrapFirebase: firebase, document: { addEventListener() {} },
    localStorage: { getItem: () => owner ? 'true' : 'false' }, console
  });
  vm.runInContext(fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'canvas.js'), 'utf8'), context);
  const canvas = window.ScrapCanvas;
  canvas.removeMemberAction = async () => { removed++; };
  const pending = canvas.openNativeMemberActions({ id: 'friend', name: 'Friend' }, true, false);
  owner = false;
  selection.resolve(1);
  await pending;
  assert.equal(removed, 0);
  assert.equal(alerts.length, 1);
});

test('native invitation waits for screenshot protection before showing the QR', async () => {
  const { app, context } = loadApp();
  const protection = deferred();
  let shown = 0;
  const canvas = { toDataURL: () => 'data:image/png;base64,test' };
  const graphic = { querySelector: () => canvas };
  const modal = { classList: { contains: () => false } };
  context.document.getElementById = () => modal;
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeInviteQr',
    Plugins: {
      DeviceLock: { enableScreenshotProtection: () => protection.promise },
      NativeInviteQr: { show: async () => { shown++; return { action: 'legacy' }; } }
    }
  };
  app.getSavedTheme = () => 'cyberpunk';
  app.activeScreen = 'screen-canvas';
  app.currentRoomId = 'room';
  const pending = app.openNativeInviteQr(graphic, Date.now() + 300000, 'room', 'user');
  assert.equal(shown, 0);
  protection.resolve({ success: true });
  await pending;
  assert.equal(shown, 1);
});

test('native invitation does not show a stale QR after changing rooms', async () => {
  const { app, context } = loadApp();
  const protection = deferred();
  let shown = 0;
  const graphic = { querySelector: () => ({ toDataURL: () => 'unused' }) };
  context.document.getElementById = () => ({ classList: { contains: () => false } });
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeInviteQr',
    Plugins: {
      DeviceLock: { enableScreenshotProtection: () => protection.promise },
      NativeInviteQr: { show: async () => { shown++; } }
    }
  };
  app.activeScreen = 'screen-canvas';
  app.currentRoomId = 'room-a';
  const pending = app.openNativeInviteQr(graphic, Date.now() + 300000, 'room-a', 'user');
  app.currentRoomId = 'room-b';
  protection.resolve({ success: true });
  await pending;
  assert.equal(shown, 0);
});

test('native doodle colors apply to the latest shared doodle', async () => {
  const { app, context } = loadApp();
  const selection = deferred();
  let clicked = 0;
  const buttons = [
    { getAttribute: () => '#39ff14', click() {} },
    { getAttribute: () => '#ff00ab', click: () => { clicked++; } }
  ];
  context.document.querySelectorAll = () => buttons;
  context.window.ScrapFirebase = { userId: 'user' };
  const latest = { type: 'doodle', color: '#39ff14', revision: 2 };
  context.window.ScrapCanvas = { elements: { doodle: latest } };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeDoodleColor',
    Plugins: { NativeDoodleColor: { show: () => selection.promise } }
  };
  app.getSavedTheme = () => 'cyberpunk';
  app.activeScreen = 'screen-canvas';
  app.currentRoomId = 'room';
  app.currentDate = '2026-01-01';
  app.selectedDoodleElementId = 'doodle';
  app.selectedDoodleData = { type: 'doodle', color: '#39ff14', revision: 1 };
  const pending = app.openNativeDoodleColor('doodle');
  selection.resolve({ action: 'select', index: 1 });
  await pending;
  assert.equal(app.selectedDoodleData, latest);
  assert.equal(clicked, 1);
});

test('native doodle colors ignore selections after changing rooms', async () => {
  const { app, context } = loadApp();
  const selection = deferred();
  let clicked = 0;
  let hidden = 0;
  context.document.querySelectorAll = () => [{ getAttribute: () => '#39ff14', click: () => { clicked++; } }];
  context.document.getElementById = () => ({ classList: { add: () => { hidden++; } } });
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeDoodleColor',
    Plugins: { NativeDoodleColor: { show: () => selection.promise } }
  };
  app.getSavedTheme = () => 'cyberpunk';
  app.activeScreen = 'screen-canvas';
  app.currentRoomId = 'room-a';
  app.currentDate = '2026-01-01';
  app.selectedDoodleElementId = 'doodle';
  app.selectedDoodleData = { type: 'doodle', color: '#39ff14' };
  const pending = app.openNativeDoodleColor('doodle');
  app.currentRoomId = 'room-b';
  selection.resolve({ action: 'select', index: 0 });
  await pending;
  assert.equal(clicked, 0);
  assert.equal(hidden, 1);
});

test('native join screen submits the token through the existing invite handler', async () => {
  const { app, context } = loadApp();
  const input = { value: '' };
  let submissions = 0;
  context.document.getElementById = id => id === 'input-invite-payload'
    ? input : { click: () => { submissions++; } };
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeJoinSpace',
    Plugins: { NativeJoinSpace: { show: async () => ({ action: 'join', token: 'invite-token' }) } }
  };
  app.getSavedTheme = () => 'cyberpunk';
  app.activeScreen = 'screen-dashboard';
  await app.openNativeJoinSpace();
  assert.equal(input.value, 'invite-token');
  assert.equal(submissions, 1);
});

test('native join screen ignores a result after the account changes', async () => {
  const { app, context } = loadApp();
  const selection = deferred();
  let clicks = 0;
  let hidden = 0;
  context.document.getElementById = () => ({
    click: () => { clicks++; },
    classList: { add: () => { hidden++; } }
  });
  context.window.ScrapFirebase = { userId: 'user-a' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeJoinSpace',
    Plugins: { NativeJoinSpace: { show: () => selection.promise } }
  };
  app.getSavedTheme = () => 'cyberpunk';
  app.activeScreen = 'screen-dashboard';
  const pending = app.openNativeJoinSpace();
  context.window.ScrapFirebase.userId = 'user-b';
  selection.resolve({ action: 'scan' });
  await pending;
  assert.equal(clicks, 0);
  assert.equal(hidden, 1);
});

test('native sticker picker delegates selection to the existing sticker handler', async () => {
  const { app, context } = loadApp();
  let clicked = 0;
  const graphic = {
    getAttribute: name => name === 'data-sticker-src' ? 'assets/stickers/croc.webp' : 'Croc',
    click: () => { clicked++; }
  };
  const emoji = { getAttribute: () => 'smile', click() {} };
  const hidden = [];
  context.document.querySelectorAll = selector => selector === '.select-graphic-btn' ? [graphic] : [emoji];
  context.document.getElementById = () => ({ classList: { add: name => hidden.push(name), remove() {} } });
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeStickerPicker',
    Plugins: { NativeStickerPicker: { show: async () => ({ action: 'graphic', index: 0 }) } }
  };
  app.getSavedTheme = () => 'cyberpunk';
  app.activeScreen = 'screen-canvas';
  app.currentRoomId = 'room';
  app.currentDate = '2026-01-01';
  assert.equal(await app.openNativeStickerPicker(), true);
  assert.equal(clicked, 1);
  assert.deepEqual(hidden, ['hidden']);
});

test('native sticker picker ignores a selection after a room change', async () => {
  const { app, context } = loadApp();
  const selection = deferred();
  let clicked = 0;
  const graphic = {
    getAttribute: name => name === 'data-sticker-src' ? 'assets/stickers/croc.webp' : 'Croc',
    click: () => { clicked++; }
  };
  context.document.querySelectorAll = selector => selector === '.select-graphic-btn'
    ? [graphic] : [{ getAttribute: () => 'smile' }];
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeStickerPicker',
    Plugins: { NativeStickerPicker: { show: () => selection.promise } }
  };
  app.getSavedTheme = () => 'cyberpunk';
  app.activeScreen = 'screen-canvas';
  app.currentRoomId = 'room-a';
  app.currentDate = '2026-01-01';
  const pending = app.openNativeStickerPicker();
  app.currentRoomId = 'room-b';
  selection.resolve({ action: 'graphic', index: 0 });
  assert.equal(await pending, true);
  assert.equal(clicked, 0);
});

test('native custom sticker action opens the original picker for the file chooser gesture', async () => {
  const { app, context } = loadApp();
  context.document.querySelectorAll = selector => selector === '.select-graphic-btn'
    ? [{ getAttribute: name => name === 'data-sticker-src' ? 'assets/stickers/croc.webp' : 'Croc' }]
    : [{ getAttribute: () => 'smile' }];
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeStickerPicker',
    Plugins: { NativeStickerPicker: { show: async () => ({ action: 'custom' }) } }
  };
  app.getSavedTheme = () => 'cyberpunk';
  app.activeScreen = 'screen-canvas';
  app.currentRoomId = 'room';
  app.currentDate = '2026-01-01';
  assert.equal(await app.openNativeStickerPicker(), false);
});

test('native connection picker starts the existing connection flow with its selected options', async () => {
  const { app, context } = loadApp();
  const clicks = [];
  const option = (value, label) => ({
    textContent: label,
    getAttribute: () => value,
    classList: { contains: () => false },
    click: () => clicks.push(value)
  });
  const categories = [option('family', 'Family'), option('heartbeat', 'Heartbeat')];
  const vibes = [option('Ride or Die', 'Ride or Die'), option('Chaos Twin', 'Chaos Twin')];
  const themes = [option('neon', 'Neon'), option('yarn', 'Yarn')];
  context.document.querySelectorAll = selector => ({
    '.connection-category-tab': categories,
    '.select-vibe-btn': vibes,
    '.select-thread-theme-btn': themes
  })[selector];
  context.document.getElementById = id => ({ textContent: '', click: () => clicks.push(id) });
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeConnectionPicker',
    Plugins: { NativeConnectionPicker: {
      show: async () => ({ action: 'start', category: 0, vibe: 1, theme: 1 })
    } }
  };
  app.getSavedTheme = () => 'cyberpunk';
  app.activeScreen = 'screen-canvas';
  app.currentRoomId = 'room';
  app.currentDate = '2026-01-01';
  await app.openNativeConnectionPicker();
  assert.deepEqual(clicks, ['family', 'Chaos Twin', 'yarn', 'btn-create-connection']);
});

test('native connection picker does not start linking after a room change', async () => {
  const { app, context } = loadApp();
  const selection = deferred();
  let clicks = 0;
  let hidden = 0;
  const option = {
    textContent: 'Family',
    getAttribute: () => 'family',
    classList: { contains: () => false },
    click: () => { clicks++; }
  };
  context.document.querySelectorAll = () => [option];
  context.document.getElementById = () => ({ textContent: '', classList: { add: () => { hidden++; } } });
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeConnectionPicker',
    Plugins: { NativeConnectionPicker: { show: () => selection.promise } }
  };
  app.getSavedTheme = () => 'cyberpunk';
  app.activeScreen = 'screen-canvas';
  app.currentRoomId = 'room-a';
  app.currentDate = '2026-01-01';
  const pending = app.openNativeConnectionPicker();
  app.currentRoomId = 'room-b';
  selection.resolve({ action: 'start', category: 0, vibe: 0, theme: 0 });
  await pending;
  assert.equal(clicks, 0);
  assert.equal(hidden, 1);
});

test('native connection management delegates saving to the existing connection handler', async () => {
  const { app, context } = loadApp();
  const clicks = [];
  const option = (value, label) => ({
    textContent: label,
    getAttribute: () => value,
    classList: { contains: () => true },
    click: () => clicks.push(value)
  });
  context.document.querySelectorAll = selector => ({
    '.connection-manage-category-tab': [option('family', 'Family')],
    '.manage-vibe-btn': [option('Chaos Twin', 'Chaos Twin')],
    '.manage-thread-theme-btn': [option('yarn', 'Yarn')]
  })[selector];
  context.document.getElementById = id => ({ textContent: '', click: () => clicks.push(id) });
  context.window.ScrapFirebase = { userId: 'user' };
  context.window.ScrapCanvas = { connections: { connection: {} } };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeConnectionPicker',
    Plugins: { NativeConnectionPicker: {
      show: async () => ({ action: 'save', category: 0, vibe: 0, theme: 0 })
    } }
  };
  app.getSavedTheme = () => 'cyberpunk';
  app.activeScreen = 'screen-canvas';
  app.currentRoomId = 'room';
  app.currentDate = '2026-01-01';
  app.nativeManagingConnectionId = 'connection';
  await app.openNativeConnectionPicker('manage', 'connection');
  assert.deepEqual(clicks, ['family', 'Chaos Twin', 'yarn', 'btn-save-manage-connection']);
});

test('native member actions use the current room and existing management handler', async () => {
  const { app, context } = loadApp();
  const selection = deferred();
  let clicked = 0;
  const row = { getAttribute: () => 'friend', click: () => { clicked++; } };
  const firebase = { userId: 'user-a', roomId: 'room-a' };
  context.window.ScrapFirebase = firebase;
  context.window.ScrapCanvas = {
    updateActiveMembersListUI() {
      app.nativeMembersSnapshot = [{ id: 'friend', name: 'Friend', active: true, blocked: false, isMe: false }];
    }
  };
  context.window.Capacitor = { Plugins: { NativeMembers: {
    show: () => selection.promise,
    update: async () => ({}),
    dismiss: async () => ({})
  } } };
  context.document.getElementById = () => ({ querySelectorAll: () => [row] });
  app.currentRoomId = 'room-a';
  app.activeScreen = 'screen-canvas';
  app.getSavedTheme = () => 'cyberpunk';
  const pending = app.openNativeMembers();
  selection.resolve({ action: 'manage', id: 'friend' });
  assert.equal(await pending, false);
  assert.equal(clicked, 1);
});

test('native member actions are ignored after changing rooms', async () => {
  const { app, context } = loadApp();
  const selection = deferred();
  const firebase = { userId: 'user-a', roomId: 'room-a' };
  context.window.ScrapFirebase = firebase;
  context.window.ScrapCanvas = {
    updateActiveMembersListUI() { app.nativeMembersSnapshot = []; }
  };
  context.window.Capacitor = { Plugins: { NativeMembers: {
    show: () => selection.promise,
    update: async () => ({}),
    dismiss: async () => ({})
  } } };
  app.currentRoomId = 'room-a';
  app.activeScreen = 'screen-canvas';
  app.getSavedTheme = () => 'cyberpunk';
  const pending = app.openNativeMembers();
  app.currentRoomId = 'room-b';
  firebase.roomId = 'room-b';
  selection.resolve({ action: 'manage', id: 'friend' });
  assert.equal(await pending, true);
});

test('native mood selections keep the existing room and stop after the room changes', async () => {
  const { app, context } = loadApp();
  const selection = deferred();
  const saved = [];
  let onMood;
  let removed = false;
  const firebase = { userId: 'user-a' };
  context.ScrapFirebase = firebase;
  context.window.ScrapFirebase = firebase;
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeMood',
    Plugins: { NativeMood: {
      show: () => selection.promise,
      update: async () => ({}),
      dismiss: async () => ({}),
      async addListener(name, callback) {
        onMood = callback;
        return { async remove() { removed = true; } };
      }
    } }
  };
  app.activeScreen = 'screen-canvas';
  app.currentRoomId = 'room-a';
  app.currentDate = '2026-01-01';
  app.getSavedTheme = () => 'cyberpunk';
  app.renderMoodCalendarFeed = () => {
    app.nativeMoodSnapshot = { title: 'Mood', selected: '', options: [{ emoji: 'sun', label: 'Happy' }], friends: [] };
  };
  app.saveMood = async mood => saved.push(mood);
  const pending = app.openNativeMood();
  await new Promise(resolve => setImmediate(resolve));
  onMood({ mood: 'sun' });
  await new Promise(resolve => setImmediate(resolve));
  assert.deepEqual(saved, ['sun']);
  app.currentRoomId = 'room-b';
  onMood({ mood: 'sun' });
  await new Promise(resolve => setImmediate(resolve));
  selection.resolve({ action: 'close' });
  assert.equal(await pending, true);
  assert.deepEqual(saved, ['sun']);
  assert.equal(removed, true);
});

test('native mood receives shared updates and closes when the room changes', () => {
  const { app, context } = loadApp();
  const updates = [];
  let dismissals = 0;
  const moodButton = {
    classList: { add() {}, remove() {} },
    getAttribute: name => name === 'data-mood' ? 'sun' : 'Happy'
  };
  const feed = { innerHTML: '', appendChild() {} };
  const title = { innerText: '' };
  context.document.getElementById = id => ({
    'mood-radar-feed': feed,
    'mood-radar-title': title,
    'modal-mood-calendar': { classList: { contains: () => false } },
    'mood-radar-badge': { style: {} }
  })[id] || null;
  context.document.querySelectorAll = () => [moodButton];
  context.document.createElement = () => ({});
  context.window.pb = null;
  const firebase = {
    userId: 'user-a',
    elements: { one: { type: 'mood', date: '2026-01-01', userName: 'Friend', moodEmoji: 'sun' } }
  };
  context.ScrapFirebase = firebase;
  context.window.ScrapFirebase = firebase;
  app.currentRoomId = 'room-a';
  app.currentDate = '2026-01-01';
  app.nativeMoodRoomId = 'room-a';
  app.nativeMoodDate = '2026-01-01';
  app.nativeMoodUserId = 'user-a';
  app.isOpeningNativeMood = true;
  app.nativeMoodPlugin = {
    update(state) { updates.push(state); return Promise.resolve(); },
    dismiss() { dismissals++; return Promise.resolve(); }
  };
  app.renderMoodCalendarFeed();
  assert.equal(updates[0].friends[0].name, 'Friend');
  app.currentRoomId = 'room-b';
  app.renderMoodCalendarFeed();
  assert.equal(dismissals, 1);
});

test('native spaces opens the latest room data after a realtime update', async () => {
  const { app, context } = loadApp();
  const selection = deferred();
  const opened = [];
  context.window.ScrapFirebase = { userId: 'user-a' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeSpaces',
    Plugins: { NativeSpaces: {
      show: () => selection.promise,
      update: async () => ({}),
      dismiss: async () => ({})
    } }
  };
  app.activeScreen = 'screen-dashboard';
  app.getSavedTheme = () => 'cyberpunk';
  app.nativeSpacesSnapshot = { userId: 'user-a', spaces: [{ id: 'one', title: 'Old', isGroup: false }] };
  app.openRoom = async (id, title) => opened.push([id, title]);
  const pending = app.openNativeSpaces();
  app.nativeSpacesSnapshot = { userId: 'user-a', spaces: [{ id: 'one', title: 'Updated', isGroup: true }] };
  selection.resolve({ action: 'open', id: 'one' });
  assert.equal(await pending, true);
  assert.deepEqual(opened, [['one', 'Updated']]);
});

test('native spaces does not expose a previous user or act after account changes', async () => {
  const { app, context } = loadApp();
  const selection = deferred();
  let openings = 0;
  context.window.ScrapFirebase = { userId: 'user-b' };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: () => true,
    Plugins: { NativeSpaces: {
      show() { openings++; return selection.promise; },
      update: async () => ({}),
      dismiss: async () => ({})
    } }
  };
  app.activeScreen = 'screen-dashboard';
  app.getSavedTheme = () => 'cyberpunk';
  app.nativeSpacesSnapshot = { userId: 'user-a', spaces: [] };
  assert.equal(await app.openNativeSpaces(), false);
  assert.equal(openings, 0);
  app.nativeSpacesSnapshot = { userId: 'user-b', spaces: [] };
  const pending = app.openNativeSpaces();
  assert.equal(await app.openNativeSpaces(), true);
  assert.equal(openings, 1);
  context.window.ScrapFirebase.userId = 'user-c';
  selection.resolve({ action: 'add' });
  assert.equal(await pending, true);
});

test('native appearance applies existing theme and glow settings', async () => {
  const { app, context } = loadApp();
  const values = new Map([
    ['scrap_theme', 'cyberpunk'],
    ['scrap_edge_glow_enabled', 'false']
  ]);
  context.localStorage = {
    getItem: key => values.get(key) || null,
    setItem: (key, value) => values.set(key, value)
  };
  let request;
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeAppearance',
    Plugins: { NativeAppearance: { show: async options => {
      request = options;
      return { action: 'theme', value: 'classical', glowEnabled: true };
    } } }
  };
  const calls = [];
  app.applyTheme = value => calls.push(['theme', value]);
  app.applyEdgeGlow = () => calls.push(['glow']);
  app.renderDashboardRooms = () => calls.push(['rooms']);

  assert.equal(await app.openNativeAppearance(), true);
  assert.equal(request.theme, 'cyberpunk');
  assert.equal(values.get('scrap_theme'), 'classical');
  assert.equal(values.get('scrap_edge_glow_enabled'), 'true');
  assert.deepEqual(calls, [['glow'], ['theme', 'classical'], ['rooms']]);
});

test('native appearance falls back to existing custom image flow and rejects invalid choices', async () => {
  const { app, context } = loadApp();
  let result = { action: 'upload_custom', glowEnabled: false };
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: () => true,
    Plugins: { NativeAppearance: { show: async () => result } }
  };
  assert.equal(await app.openNativeAppearance(), false);
  result = { action: 'theme', value: 'unknown', glowEnabled: false };
  assert.equal(await app.openNativeAppearance(), false);
  assert.equal(app.isOpeningNativeAppearance, false);
});

test('native photo options delegate to existing camera and gallery flows', async () => {
  const { app, context } = loadApp();
  const calls = [];
  let choice = 'camera';
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativeCaptureOptions',
    Plugins: { NativeCaptureOptions: { show: async () => ({ choice }) } }
  };
  app.captureNativePhoto = async () => calls.push('camera');
  app.pickNativePhotoFromLibrary = async () => calls.push('gallery');
  app.showScreen = screen => calls.push(screen);

  await app.openPhotoCaptureOptions();
  choice = 'gallery';
  await app.openPhotoCaptureOptions();
  choice = 'cancel';
  await app.openPhotoCaptureOptions();
  assert.deepEqual(calls, ['camera', 'gallery']);
});

test('native photo options retain the existing capture screen when unavailable or failing', async () => {
  const { app, context } = loadApp();
  const calls = [];
  const alerts = [];
  context.alert = message => alerts.push(message);
  app.showScreen = screen => calls.push(screen);
  await app.openPhotoCaptureOptions();

  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: () => true,
    Plugins: { NativeCaptureOptions: { show: async () => { throw new Error('unavailable'); } } }
  };
  await app.openPhotoCaptureOptions();
  assert.deepEqual(calls, ['screen-capture', 'screen-capture']);
  assert.equal(alerts.length, 1);
});

test('native photo options ignore duplicate taps until selection completes', async () => {
  const { app, context } = loadApp();
  const selection = deferred();
  let openings = 0;
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: () => true,
    Plugins: { NativeCaptureOptions: { show() { openings++; return selection.promise; } } }
  };
  const first = app.openPhotoCaptureOptions();
  await app.openPhotoCaptureOptions();
  assert.equal(openings, 1);
  selection.resolve({ choice: 'cancel' });
  await first;
  assert.equal(app.isOpeningPhotoCaptureOptions, false);
});

test('batch preview shows each selected photo and releases previews on cancel', async () => {
  const { app, context } = loadApp();
  function element() {
    const listeners = {};
    return {
      children: [], classList: { add() {}, remove() {} },
      addEventListener(name, handler) { listeners[name] = handler; },
      removeEventListener(name) { delete listeners[name]; },
      click() { listeners.click(); },
      appendChild(child) { this.children.push(child); },
      replaceChildren() { this.children = []; }
    };
  }
  const elements = {};
  for (const id of ['photo-batch-preview', 'photo-batch-thumbnails', 'photo-batch-title',
    'btn-photo-batch-upload', 'btn-photo-batch-edit', 'btn-photo-batch-cancel']) elements[id] = element();
  context.document.getElementById = id => elements[id];
  context.document.createElement = () => element();
  const revoked = [];
  context.URL = {
    createObjectURL: file => `blob:${file}`,
    revokeObjectURL: url => revoked.push(url)
  };
  const choice = app.showPhotoBatchPreview(['one', 'two']);
  assert.equal(elements['photo-batch-thumbnails'].children.length, 2);
  assert.equal(elements['photo-batch-title'].textContent, '2 selected photos');
  elements['btn-photo-batch-cancel'].click();
  assert.equal(await choice, 'cancel');
  assert.deepEqual(revoked, ['blob:one', 'blob:two']);
  assert.equal(elements['photo-batch-thumbnails'].children.length, 0);
});

test('native batch preview keeps photo paths and returns the selected action', async () => {
  const { app, context } = loadApp();
  app.getSavedTheme = () => 'cyberpunk';
  let received;
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativePhotoBatch',
    Plugins: { NativePhotoBatch: { show: async options => {
      received = options;
      return { action: 'upload' };
    } } }
  };
  app.currentRoomId = 'room';
  app.currentDate = '2026-01-01';
  app.activeScreen = 'screen-canvas';
  const result = await app.showPhotoBatchPreview([
    { nativeUrl: 'web:one', nativePath: 'file:///one' },
    { nativeUrl: 'web:two', nativePath: 'content://photos/two' }
  ]);
  assert.equal(result, 'upload');
  assert.deepEqual(Array.from(received.photos), ['file:///one', 'content://photos/two']);
  assert.equal(app.isOpeningNativePhotoBatch, false);
});

test('native batch preview cancels a stale action after changing the room', async () => {
  const { app, context } = loadApp();
  app.getSavedTheme = () => 'cyberpunk';
  const selection = deferred();
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativePhotoBatch',
    Plugins: { NativePhotoBatch: { show: () => selection.promise } }
  };
  app.currentRoomId = 'room-a';
  app.currentDate = '2026-01-01';
  app.activeScreen = 'screen-canvas';
  const result = app.showPhotoBatchPreview([
    { nativePath: 'file:///one' }, { nativePath: 'file:///two' }
  ]);
  app.currentRoomId = 'room-b';
  selection.resolve({ action: 'upload' });
  assert.equal(await result, 'cancel');
});

test('native batch preview falls back for browser files and native preview errors', async () => {
  const { app, context } = loadApp();
  app.getSavedTheme = () => 'cyberpunk';
  let calls = 0;
  context.window.Capacitor = {
    isNativePlatform: () => true,
    isPluginAvailable: name => name === 'NativePhotoBatch',
    Plugins: { NativePhotoBatch: { show: async () => { calls++; throw new Error('unavailable'); } } }
  };
  app.showWebPhotoBatchPreview = () => 'edit';
  assert.equal(await app.showPhotoBatchPreview(['one', 'two']), 'edit');
  assert.equal(await app.showPhotoBatchPreview([
    { nativePath: 'file:///one' }, { nativePath: 'file:///two' }
  ]), 'edit');
  assert.equal(calls, 1);
});

test('quick upload prepares every photo without waiting for network uploads', async () => {
  const { app } = loadApp();
  app.currentRoomId = 'room';
  app.currentDate = '2026-01-01';
  app.showPhotoBatchPreview = async () => 'upload';
  const firstUpload = deferred();
  const processed = [];
  const uploaded = [];
  app.processCapturedFile = async (file, options) => {
    processed.push([file, options.skipFraming]);
    options.scheduleUpload(async () => {
      uploaded.push(file);
      if (file === 'one') await firstUpload.promise;
    });
  };

  await app.processPhotoSelection(['one', 'two', 'three']);
  assert.deepEqual(processed, [['one', true], ['two', true], ['three', true]]);
  assert.deepEqual(uploaded, ['one']);
  firstUpload.resolve();
  await new Promise(resolve => setImmediate(resolve));
  assert.deepEqual(uploaded, ['one', 'two', 'three']);
});

test('single photo uses the existing editor and batch cancellation does nothing', async () => {
  const { app } = loadApp();
  const calls = [];
  app.showPhotoBatchPreview = async () => 'cancel';
  app.processCapturedFile = async (...args) => { calls.push(args); };
  await app.processPhotoSelection(['one']);
  await app.processPhotoSelection(['one', 'two']);
  assert.deepEqual(calls, [['one']]);
  assert.equal(app.isProcessingPhotoSelection, false);
});

test('native gallery preview is shown before photo files are read', async () => {
  const { app, context } = loadApp();
  let reads = 0;
  context.fetch = () => { reads++; throw new Error('Cancelled photos should not be read'); };
  app.currentRoomId = 'room';
  app.showPhotoBatchPreview = async photos => {
    assert.equal(photos[0].nativeUrl, 'native:one');
    assert.equal(reads, 0);
    return 'cancel';
  };
  await app.processPhotoSelection([{ nativeUrl: 'native:one' }, { nativeUrl: 'native:two' }]);
  assert.equal(reads, 0);
});

test('Android mirrored EXIF orientations are normalized without changing ordinary photos', async () => {
  const { app, context } = loadApp();
  const transforms = [];
  const sizes = [];
  const revoked = [];
  context.URL = { createObjectURL: () => 'blob:snap', revokeObjectURL: url => revoked.push(url) };
  context.Image = class {
    constructor() { this.naturalWidth = 40; this.naturalHeight = 20; }
    set src(value) { queueMicrotask(() => this.onload()); }
  };
  context.File = class {
    constructor(parts, name, options) { this.name = name; this.type = options.type; }
  };
  context.document.createElement = () => {
    const canvas = {
      getContext: () => ({
        setTransform: (...values) => transforms.push(values),
        drawImage: () => sizes.push([canvas.width, canvas.height])
      }),
      toBlob: callback => callback({})
    };
    return canvas;
  };
  const file = { name: 'snap.jpg' };
  assert.equal(await app.correctNativeSnapOrientation(file, 1), file);
  for (const orientation of [2, 4, 5, 7]) {
    assert.equal((await app.correctNativeSnapOrientation(file, String(orientation))).name, file.name);
  }
  assert.deepEqual(transforms, [
    [-1, 0, 0, 1, 40, 0], [1, 0, 0, -1, 0, 20],
    [0, 1, 1, 0, 0, 0], [0, -1, -1, 0, 20, 40]
  ]);
  assert.deepEqual(sizes, [[40, 20], [40, 20], [20, 40], [20, 40]]);
  assert.equal(revoked.length, 4);
});

test('only Android native capture applies mirrored EXIF correction', async () => {
  const { app, context } = loadApp();
  const corrected = [];
  const processed = [];
  let platform = 'android';
  context.atob = () => 'a';
  context.Blob = class {};
  context.File = class { constructor(parts, name) { this.name = name; } };
  context.window.Capacitor = {
    getPlatform: () => platform,
    Plugins: { Camera: { getPhoto: async options => {
      assert.equal(options.correctOrientation, true);
      return { base64String: 'YQ==', exif: { Orientation: '2' } };
    } } }
  };
  app.correctNativeSnapOrientation = async (file, orientation) => { corrected.push(orientation); return file; };
  app.processCapturedFile = async file => { processed.push(file); };
  await app.captureNativePhoto();
  platform = 'ios';
  await app.captureNativePhoto();
  assert.deepEqual(corrected, ['2']);
  assert.equal(processed.length, 2);
});

test('photo editor flips the selected crop before saving', async () => {
  const { app, context } = loadApp();
  function button() {
    const listeners = {};
    return {
      attributes: {}, textContent: '',
      addEventListener(name, fn) { listeners[name] = fn; },
      removeEventListener(name) { delete listeners[name]; },
      setAttribute(name, value) { this.attributes[name] = value; },
      click() { listeners.click(); }
    };
  }
  const flip = button();
  const save = button();
  const cancel = button();
  const calls = [];
  const image = {
    style: {}, naturalWidth: 400, naturalHeight: 100,
    getBoundingClientRect: () => ({ left: -50, right: 350, width: 400, height: 100 })
  };
  const viewport = {
    clientWidth: 200, clientHeight: 100,
    getBoundingClientRect: () => ({ left: 0, right: 200, top: 0, height: 100, width: 200 }),
    addEventListener() {}, removeEventListener() {}
  };
  image.getBoundingClientRect = () => ({ left: -50, right: 350, top: 0, width: 400, height: 100 });
  const elements = {
    'polaroid-cropper-overlay': { classList: { add() {}, remove() {} } },
    'polaroid-cropper-img': image,
    'polaroid-cropper-viewport': viewport,
    'polaroid-cropper-zoom': { value: 1, addEventListener() {}, removeEventListener() {} },
    'btn-polaroid-cropper-save': save,
    'btn-polaroid-cropper-cancel': cancel,
    'btn-polaroid-cropper-flip': flip,
    'scrap-svg-filters': {}
  };
  context.document.getElementById = id => elements[id] || null;
  context.document.createElement = () => ({
    getContext: () => ({
      save() {}, restore() {},
      translate: (...args) => calls.push(['translate', ...args]),
      scale: (...args) => calls.push(['scale', ...args]),
      drawImage: (...args) => calls.push(['draw', ...args.slice(1)])
    }),
    toBlob: callback => callback({})
  });
  context.window.removeEventListener = () => {};
  context.URL = { createObjectURL: () => 'blob:photo', revokeObjectURL() {} };
  context.File = class { constructor(parts, name) { this.name = name; } };
  app.cleanUpAllTooltipsAndArrows = () => {};
  const framed = app.showPolaroidFramingModal({ name: 'photo.jpg' });
  assert.equal(flip.attributes['aria-pressed'], 'false');
  flip.click();
  assert.equal(flip.attributes['aria-pressed'], 'true');
  assert.match(image.style.transform, /scaleX\(-1\)/);
  save.click();
  assert.equal((await framed).name, 'photo.jpg');
  assert.deepEqual(calls, [
    ['translate', 1200, 0], ['scale', -1, 1],
    ['draw', 150, 0, 200, 100, 0, 0, 1200, 600]
  ]);
});

test('collage photos fill the viewer or fit entirely without distortion', () => {
  const window = {};
  const viewer = { clientWidth: 360, clientHeight: 720 };
  const frame = { style: {} };
  const image = { naturalWidth: 800, naturalHeight: 1600 };
  const elements = { 'story-reel-viewer': viewer, 'story-reel-frame': frame, 'story-reel-img': image };
  const context = vm.createContext({
    window, document: { addEventListener() {}, getElementById: id => elements[id] }, console
  });
  vm.runInContext(fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'canvas.js'), 'utf8'), context);
  window.ScrapCanvas.updateStoryReelImageLayout();
  assert.equal(frame.style.width, '360px');
  assert.equal(frame.style.height, '720px');
  image.naturalWidth = 1600;
  image.naturalHeight = 800;
  window.ScrapCanvas.updateStoryReelImageLayout();
  assert.equal(frame.style.width, '1440px');
  assert.equal(frame.style.height, '720px');
  window.ScrapCanvas.storyReelFitMode = 'contain';
  window.ScrapCanvas.updateStoryReelImageLayout();
  assert.equal(frame.style.width, '360px');
  assert.equal(frame.style.height, '180px');
  viewer.clientWidth = 720;
  viewer.clientHeight = 360;
  window.ScrapCanvas.updateStoryReelImageLayout();
  assert.equal(frame.style.width, '720px');
  assert.equal(frame.style.height, '360px');
});

test('individual editing stays sequential and stops if the room changes', async () => {
  const { app, context } = loadApp();
  app.currentRoomId = 'room';
  app.currentDate = '2026-01-01';
  app.showPhotoBatchPreview = async () => 'edit';
  const calls = [];
  const notices = [];
  context.alert = message => notices.push(message);
  app.processCapturedFile = async (file, options) => {
    calls.push([file, options.skipFraming]);
    app.currentRoomId = 'another-room';
  };
  await app.processPhotoSelection(['one', 'two']);
  assert.deepEqual(calls, [['one', false]]);
  assert.match(notices[0], /room or date changed/);
});

test('preparing previews remain local across canvas updates and display without decryption', async () => {
  const saved = {};
  const writes = [];
  const firebase = { roomId: 'room', elements: {}, saveElement: async (room, id) => writes.push(id) };
  const window = {};
  const context = vm.createContext({
    window, ScrapFirebase: firebase,
    document: { addEventListener() {}, querySelectorAll: () => [], getElementById: () => null },
    localStorage: { setItem(key, value) { saved[key] = value; } },
    setTimeout() {}, console
  });
  vm.runInContext(fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'canvas.js'), 'utf8'), context);
  const canvas = window.ScrapCanvas;
  canvas.currentDate = '2026-01-01';
  canvas.hasCenteredInitially = true;
  canvas.checkEmptyDateMessage = () => {};
  canvas.checkFirstPhotoTip = () => {};
  const rendered = [];
  canvas.renderOrUpdateElementDom = (id, data) => rendered.push({ id, data });

  const preview = {
    type: 'photo', date: canvas.currentDate, x: 1, y: 1,
    _preparingRoomId: 'room', _isPreparingUpload: true, _decryptedDataUrl: 'data:image/jpeg;base64,AA=='
  };
  canvas.showPreparingPhoto('new-photo', preview);
  assert.equal(rendered[0].data, preview);
  assert.equal(firebase.elements['new-photo'], undefined);
  assert.equal(JSON.parse(saved.scrap_elements_cache_room)['new-photo'], undefined);
  canvas.renderElements({});
  assert.equal(canvas.elements['new-photo'], preview);
  canvas.elements.container = { type: 'container', x: 0, y: 0, date: canvas.currentDate };
  assert.equal(canvas.findOverlappingElements('container').length, 0);
  await canvas.saveElementWithStickCheck('sticker', {
    type: 'sticker', x: 1, y: 1, width: 10, height: 10
  });
  assert.deepEqual(writes, ['sticker']);

  const hidden = new Set(['hidden']);
  const img = { src: '', classList: { remove: value => hidden.delete(value) } };
  const loader = { classList: { add: value => hidden.add(`loader:${value}`) } };
  assert.equal(canvas.displayCachedPhoto(preview, {
    querySelector: selector => selector === 'img' ? img : loader
  }), true);
  assert.equal(img.src, preview._decryptedDataUrl);
  assert.equal(hidden.has('hidden'), false);
  assert.equal(hidden.has('loader:hidden'), true);

  canvas.finishPreparingPhoto('new-photo');
  assert.equal(canvas.elements['new-photo'], undefined);
});

test('photo preview appears after safety screening and before encryption or upload', async () => {
  const { app, context } = loadApp();
  const transfer = deferred();
  const firstEncryption = deferred();
  const saved = [];
  const previews = [];
  let safetyChecks = 0;
  app.currentRoomId = 'room';
  app.currentDate = '2026-01-01';
  app.showScreen = () => {};
  let edited = 0;
  app.showPolaroidFramingModal = async file => { edited++; return file; };
  const blob = { size: 20, arrayBuffer: async () => new ArrayBuffer(8) };
  context.document.createElement = () => ({
    getContext: () => ({ drawImage() {}, clearRect() {} }),
    toBlob: callback => callback(blob)
  });
  context.Image = class {
    constructor() { this.width = 100; this.height = 100; }
    set src(value) { this.source = value; queueMicrotask(() => this.onload()); }
    get src() { return this.source; }
  };
  context.FileReader = class {
    readAsDataURL() { queueMicrotask(() => this.onload({ target: { result: 'data:image/jpeg;base64,AA==' } })); }
  };
  const firebase = {
    elements: {},
    getLocalRoomData: () => ({}),
    async saveElement(room, id, data) {
      saved.push({ room, id, data: { ...data } });
      this.elements[id] = data;
    }
  };
  const canvas = {
    elements: {},
    showPreparingPhoto(id, data) { previews.push({ id, data }); this.elements[id] = data; },
    finishPreparingPhoto(id) { delete this.elements[id]; }
  };
  context.ScrapFirebase = context.window.ScrapFirebase = firebase;
  context.window.pb.authStore = { isValid: false };
  context.ScrapCanvas = context.window.ScrapCanvas = canvas;
  context.ScrapSafety = { checkSafety: async () => { safetyChecks++; return { safe: true }; } };
  context.ScrapRecovery = { getRoomKey: async () => 'key' };
  context.ScrapCrypto = { encryptData: () => firstEncryption.promise, arrayBufferToBase64: () => 'AA==' };
  context.ScrapDrive = {
    writeLocalCacheFile: async () => {},
    resolveRoomFolder: async () => 'folder',
    uploadFile: async () => transfer.promise
  };
  let upload;
  const firstPhoto = app.processCapturedFile({ name: 'one.jpg' }, {
    context: { roomId: 'room', date: '2026-01-01' },
    scheduleUpload: callback => { upload = callback; }
  });
  await new Promise(resolve => setTimeout(resolve, 20));
  assert.equal(edited, 1);
  assert.equal(safetyChecks, 1);
  assert.equal(previews.length, 1);
  assert.equal(previews[0].data._decryptedDataUrl, 'data:image/jpeg;base64,AA==');
  assert.equal(previews[0].data._isPreparingUpload, true);
  assert.equal(saved.length, 0);
  firstEncryption.resolve(new ArrayBuffer(8));
  await firstPhoto;
  assert.equal(saved.length, 1);
  assert.equal(canvas.elements[previews[0].id], undefined);
  assert.equal(saved[0].data._isPendingSync, true);
  assert.match(saved[0].data._decryptedDataUrl, /^data:image\/jpeg/);
  const uploading = upload();
  await new Promise(resolve => setImmediate(resolve));
  delete firebase.elements[saved[0].id];
  transfer.resolve({ id: 'uploaded' });
  await uploading;
  assert.equal(saved.length, 1);

  const overlay = { classList: { remove() {} } };
  const originalGetElement = context.document.getElementById;
  context.document.getElementById = id => id === 'safety-guard-overlay' ? overlay : originalGetElement(id);
  context.ScrapSafety.checkSafety = async () => ({ safe: false });
  let blockedUpload = false;
  await app.processCapturedFile({ name: 'unsafe.jpg' }, {
    skipFraming: true,
    context: { roomId: 'room', date: '2026-01-01' },
    scheduleUpload: () => { blockedUpload = true; }
  });
  assert.equal(saved.length, 1);
  assert.equal(blockedUpload, false);
  assert.equal(previews.length, 1);

  context.ScrapSafety.checkSafety = async () => ({ safe: true });
  const encryption = deferred();
  context.ScrapCrypto.encryptData = () => encryption.promise;
  const processing = app.processCapturedFile({ name: 'next.jpg' }, {
    skipFraming: true,
    context: { roomId: 'room', date: '2026-01-01' },
    scheduleUpload: () => { throw new Error('Should not upload to a different room'); }
  });
  await new Promise(resolve => setImmediate(resolve));
  app.currentRoomId = 'another-room';
  encryption.resolve(new ArrayBuffer(8));
  assert.equal(await processing, 'context-changed');
  assert.equal(saved.length, 1);
  assert.equal(Object.keys(canvas.elements).length, 0);

  app.currentRoomId = 'room';
  context.ScrapRecovery.getRoomKey = async () => null;
  const errors = [];
  context.alert = message => errors.push(message);
  await app.processCapturedFile({ name: 'missing-key.jpg' }, {
    skipFraming: true,
    context: { roomId: 'room', date: '2026-01-01' }
  });
  assert.equal(saved.length, 1);
  assert.equal(Object.keys(canvas.elements).length, 0);
  assert.match(errors[0], /Could not prepare/);
});

test('sync serializes overlapping updates and acknowledges only the sent snapshot', async () => {
  const window = { addEventListener() {}, ScrapApp: { currentDate: '2026-01-01' } };
  const document = { addEventListener() {} };
  const firstUpdate = deferred();
  const secondUpdate = deferred();
  const updates = [];
  const pb = {
    authStore: { isValid: true },
    collection() {
      return { update(id, data) {
        updates.push(JSON.parse(data.board_state));
        return updates.length === 1 ? firstUpdate.promise : secondUpdate.promise;
      } };
    }
  };
  window.pb = pb;
  const context = vm.createContext({
    window, document, pb, console, navigator: { onLine: true }, setTimeout, clearTimeout,
    localStorage: { removeItem() {} }
  });
  vm.runInContext(fs.readFileSync(path.join(__dirname, '..', 'www', 'js', 'pocketbase.js'), 'utf8'), context);
  const sync = window.ScrapFirebase;
  sync.roomId = 'room';
  sync.isInitialLoadDone = true;
  sync.elements = {
    first: { id: 'first', updatedAt: 1, _isPendingSync: true },
    pending: { id: 'pending', updatedAt: 1, _isPendingSync: true, _pendingFileName: 'photo.enc' }
  };
  sync.saveLocalRoomData = () => {};
  const first = sync.syncBoardToPocketBase();
  sync.elements.second = { id: 'second', updatedAt: 2, _isPendingSync: true };
  const second = sync.syncBoardToPocketBase();
  assert.equal(updates.length, 1);
  assert.equal(updates[0].elements.first._isPendingSync, undefined);
  assert.equal(updates[0].elements.second, undefined);
  assert.equal(updates[0].elements.pending, undefined);
  firstUpdate.resolve({ id: 'room' });
  await first;
  assert.equal(sync.elements.first._isPendingSync, undefined);
  assert.equal(sync.elements.second._isPendingSync, true);
  assert.equal(updates.length, 2);
  secondUpdate.resolve({ id: 'room' });
  await second;
  assert.equal(sync.elements.second._isPendingSync, undefined);
});
