import { load, save, pick, LOOK } from './common.js';

// Web pages never need the key, so keep the settings away from code that runs in them.
chrome.storage.local.setAccessLevel?.({ accessLevel: 'TRUSTED_CONTEXTS' });

/** What the popup shows: { tabId, title } while running, else null. Survives restarts of this worker. */
const running = async () => (await chrome.storage.session.get('run')).run ?? null;
const setState = (run, error = '') => Promise.all([
  chrome.storage.session.set({ run, error }),
  chrome.action.setBadgeText({ text: run ? 'ON' : error ? '!' : '' }),
  chrome.action.setBadgeBackgroundColor({ color: run ? '#C6FF00' : '#FF8A80' }),
]);

// One start or stop at a time.
let queue = Promise.resolve();
const serial = job => (queue = queue.then(job, job));

const toTab = (tabId, message) => chrome.tabs.sendMessage(tabId, message).catch(() => {});
const toOffscreen = message => chrome.runtime.sendMessage({ to: 'offscreen', ...message });

async function inject(tabId) {
  await chrome.scripting.executeScript({ target: { tabId }, files: ['roller.js', 'content.js'] });
  await toTab(tabId, { type: 'look', look: pick(await load(), LOOK) });
}

async function start(tabId) {
  const settings = await load();
  if (!settings.key) {
    await chrome.tabs.create({ url: 'app.html#settings' });
    return setState(null, 'আগে আপনার Gemini API key বসান');
  }
  await stop();
  try {
    await inject(tabId);
  } catch {
    return setState(null, 'এই পাতায় চলবে না। ভিডিওর পাতা খুলে চালু করুন।');
  }
  try {
    const { title } = await chrome.tabs.get(tabId);
    const streamId = await chrome.tabCapture.getMediaStreamId({ targetTabId: tabId });
    await chrome.offscreen.createDocument({ url: 'offscreen.html', reasons: ['USER_MEDIA'], justification: 'Listens to the tab to make its subtitle' });
    await setState({ tabId, title });
    await toTab(tabId, { type: 'message', text: 'Gemini-তে সংযোগ হচ্ছে…', ms: 20_000 });
    const { error } = await toOffscreen({ type: 'start', tabId, title, streamId, settings: pick(settings, ['key', 'source', 'target']) });
    if (error) throw new Error(error);
  } catch (e) {
    await stop(`সাউন্ড ধরা গেল না। পাতাটা রিফ্রেশ করে আবার চেষ্টা করুন। (${e.message})`);
  }
}

async function stop(error = '') {
  const run = await running();
  if (await chrome.offscreen.hasDocument()) {
    await toOffscreen({ type: 'stop' }).catch(() => {});
    await chrome.offscreen.closeDocument().catch(() => {});
  }
  if (run) await toTab(run.tabId, { type: 'stop', text: error });
  await setState(null, error);
}

const toggle = tabId => serial(async () => await running() ? stop() : start(tabId));

chrome.runtime.onMessage.addListener((m, sender, answer) => {
  if (m.to !== 'background') return;
  if (m.type === 'tab') toTab(m.tabId, m.message);
  else if (m.type === 'toggle') { toggle(m.tabId).then(() => answer({})); return true; }
  else if (m.type === 'ended') serial(async () => { if (await running()) await stop(m.error); });
  // The subtitle was dragged or resized on the page.
  else if (m.type === 'look') save(pick({ ...m.look }, ['size', 'pos'].filter(n => Number.isFinite(m.look[n]))));
  else if (m.type === 'silent') chrome.tabs.get(m.tabId).then(tab => {
    if (tab.audible) toTab(m.tabId, { type: 'message', text: 'এই ভিডিওর সাউন্ড ব্রাউজার দিচ্ছে না, তাই সাবটাইটেল হবে না।', ms: 10_000 });
  }, () => {});
});

chrome.commands.onCommand.addListener((_, tab) => { if (tab?.id) toggle(tab.id); });

chrome.storage.onChanged.addListener(async (changes, area) => {
  if (area !== 'local') return;
  const run = await running();
  if (!run) return;
  const settings = await load();
  if (LOOK.some(n => n in changes)) toTab(run.tabId, { type: 'look', look: pick(settings, LOOK) });
  if (settings.key && ['key', 'source', 'target'].some(n => n in changes)) {
    await toTab(run.tabId, { type: 'message', text: 'নতুন সেটিংস চালু হচ্ছে…', ms: 20_000 });
    toOffscreen({ type: 'restart', settings: pick(settings, ['key', 'source', 'target']) }).catch(() => {});
  }
});

chrome.tabs.onRemoved.addListener(id => serial(async () => { if ((await running())?.tabId === id) await stop(); }));

// The next page in the same tab starts without the subtitle on it.
chrome.tabs.onUpdated.addListener((id, info) => {
  if (info.status !== 'complete') return;
  serial(async () => {
    if ((await running())?.tabId !== id) return;
    if (await chrome.tabs.sendMessage(id, { type: 'ping' }).catch(() => false)) return;
    await inject(id).catch(() => stop('নতুন সাইটে গেছেন, তাই বন্ধ হয়েছে। এখানে আবার চালু করুন।'));
  });
});

// Left over from before the browser or the extension was restarted.
for (const event of [chrome.runtime.onStartup, chrome.runtime.onInstalled]) event.addListener(() => serial(() => stop()));
