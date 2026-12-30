// Runs the real extension in Chromium, on a page with a video that has sound, against a stand-in for Gemini.
import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { once } from 'node:events';
import { cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';
import { WebSocketServer } from 'ws';
const { chromium } = createRequire(import.meta.url)('playwright');

const source = fileURLToPath(new URL('..', import.meta.url));
const work = mkdtempSync(join(tmpdir(), 'live-subtitle-'));
const shots = process.env.SHOTS;
if (shots) mkdirSync(shots, { recursive: true });
const sleep = ms => new Promise(r => setTimeout(r, ms));
async function eventually(what, check, ms = 6_000) {
  for (const end = Date.now() + ms; ; await sleep(100)) {
    const value = await check();
    if (value) return value;
    assert(Date.now() < end, `never happened: ${what}`);
  }
}

execFileSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', 'color=0x4a6a85:s=640x360:r=10:d=120', '-f', 'lavfi', '-i', 'sine=440:d=120', '-c:v', 'libvpx', '-b:v', '100k', '-c:a', 'libopus', join(work, 'v.webm')]);

const SPEECH = ['তুমি কোথায় যাচ্ছ? ', 'আমি তো অনেকক্ষণ ধরে ', 'তোমার জন্যই এখানে অপেক্ষা করছিলাম। ', 'চলো এখন একসাথে বাড়ি ফিরি।'];
const heard = [];
const setups = [];
// A strict policy, as big sites have, must not hurt the subtitle.
const CSP = "default-src 'self'; style-src 'self'; font-src 'none'; require-trusted-types-for 'script'";
const page = body => `<!DOCTYPE html><title>Test movie</title><link rel="stylesheet" href="/s.css">${body}`;
const PAGES = {
  '/': page('<h1>Movie</h1><div id="player"><video id="v" src="/v.webm" loop controls></video></div>'),
  '/next': page('<h1>Next</h1><video id="v" src="/v.webm" loop controls></video>'),
  '/embed': page('<h1>Embedded</h1><iframe id="f" src="/" allow="autoplay; fullscreen"></iframe>'),
};
const server = createServer((req, res) => {
  if (req.url === '/v.webm') {
    const all = readFileSync(join(work, 'v.webm'));
    const from = Number(/bytes=(\d+)/.exec(req.headers.range)?.[1] ?? 0);
    return res.writeHead(206, { 'content-type': 'video/webm', 'accept-ranges': 'bytes', 'content-range': `bytes ${from}-${all.length - 1}/${all.length}` }).end(all.subarray(from));
  }
  if (req.url === '/s.css') return res.writeHead(200, { 'content-type': 'text/css' }).end('body{margin:0;background:#222;color:#eee}video,iframe{display:block;width:1000px;height:562px;border:0;background:#4a6a85}');
  if (PAGES[req.url]) return res.writeHead(200, { 'content-type': 'text/html', 'content-security-policy': CSP }).end(PAGES[req.url]);
  res.writeHead(404).end();
});
new WebSocketServer({ server }).on('connection', ws => {
  let chunks = 0;
  const send = o => ws.send(Buffer.from(JSON.stringify(o)));
  ws.on('message', data => {
    const m = JSON.parse(data);
    if (m.setup) { setups.push(m.setup); return send({ setupComplete: {} }); }
    heard.push(Buffer.from(m.realtimeInput.audio.data, 'base64'));
    const piece = SPEECH[chunks++ / 5 % 12]; // two seconds of speech, then a pause
    if (piece) send({ serverContent: { inputTranscription: { text: 'तुम कहाँ जा रहे हो? ' }, outputTranscription: { text: piece } } });
  });
});
await once(server.listen(0, '127.0.0.1'), 'listening');
const site = `http://127.0.0.1:${server.address().port}`;

// A copy that talks to the stand-in and may work on the test page without a click on its icon.
const copy = join(work, 'extension');
cpSync(source, copy, { recursive: true, filter: f => !f.endsWith('/test') });
const manifest = JSON.parse(readFileSync(join(copy, 'manifest.json')));
manifest.host_permissions = ['http://127.0.0.1/*'];
writeFileSync(join(copy, 'manifest.json'), JSON.stringify(manifest));
const common = readFileSync(join(copy, 'common.js'), 'utf8');
assert(common.includes('https://generativelanguage.googleapis.com'));
writeFileSync(join(copy, 'common.js'), common.replace('https://generativelanguage.googleapis.com', site));
const id = [...createHash('sha256').update(Buffer.from(manifest.key, 'base64')).digest('hex').slice(0, 32)].map(c => String.fromCharCode(97 + parseInt(c, 16))).join('');

const context = await chromium.launchPersistentContext(join(work, 'profile'), {
  channel: 'chromium', viewport: { width: 1200, height: 760 },
  ignoreDefaultArgs: ['--mute-audio'], // it silences the capture too
  args: [`--disable-extensions-except=${copy}`, `--load-extension=${copy}`, `--allowlisted-extension-id=${id}`, '--autoplay-policy=no-user-gesture-required'],
});
test.after(async () => {
  await context.close();
  server.closeAllConnections();
  server.close();
  rmSync(work, { recursive: true, force: true });
});
const worker = context.serviceWorkers()[0] ?? await context.waitForEvent('serviceworker');
const tab = context.pages()[0];
const ext = await context.newPage();
await ext.goto(`chrome-extension://${id}/popup.html`);
const shot = async (p, name) => { if (shots) await p.screenshot({ path: join(shots, `${name}.png`) }); };
const state = () => ext.evaluate(() => chrome.storage.session.get(['run', 'error']));
const toggle = () => ext.evaluate(async url => {
  const [t] = await chrome.tabs.query({ url: `${url}/*` });
  await chrome.runtime.sendMessage({ to: 'background', type: 'toggle', tabId: t.id });
}, site);
const set = values => ext.evaluate(v => chrome.storage.local.set(v), values);
const play = p => p.evaluate(() => document.querySelector('video').play());
/** What is on the page: text of each visible line, and where. */
const subtitle = p => p.evaluate(() => {
  const host = [...document.querySelectorAll('[popover]')].find(e => e.shadowRoot);
  if (!host?.matches(':popover-open')) return null;
  const spans = [...host.shadowRoot.firstElementChild.lastElementChild.querySelectorAll('span')];
  const boxes = spans.map(s => s.getBoundingClientRect());
  return { lines: spans.map(s => s.textContent), left: Math.min(...boxes.map(b => b.left)), right: Math.max(...boxes.map(b => b.right)), top: Math.min(...boxes.map(b => b.top)), bottom: Math.max(...boxes.map(b => b.bottom)), size: parseFloat(getComputedStyle(spans[0] ?? host).fontSize),
    // Really the uppermost thing on the page, not just present.
    onTop: boxes.every(b => document.elementFromPoint((b.left + b.right) / 2, (b.top + b.bottom) / 2) === host) };
});
/** Lime pixels in the lower part of what is really painted. */
const painted = async p => ext.evaluate(async png => {
  const image = await createImageBitmap(await (await fetch(`data:image/png;base64,${png}`)).blob());
  const c = new OffscreenCanvas(image.width, image.height).getContext('2d');
  c.drawImage(image, 0, 0);
  const { data } = c.getImageData(0, image.height * 0.7, image.width, image.height * 0.3);
  let n = 0;
  for (let i = 0; i < data.length; i += 4) if (data[i] > 170 && data[i + 1] > 220 && data[i + 2] < 60) n++;
  return n;
}, (await p.screenshot()).toString('base64'));
const fullscreen = async (p, frame, selector, x, y) => {
  await frame.evaluate(s => { document.onclick = () => document.querySelector(s).requestFullscreen(); }, selector);
  await p.mouse.click(x, y);
  await eventually('full screen', () => p.evaluate(() => !!document.fullscreenElement));
  await frame.evaluate(() => { document.onclick = null; });
};
const leave = async p => {
  await p.evaluate(() => document.exitFullscreen());
  await eventually('window', () => p.evaluate(() => !document.fullscreenElement));
};
const speech = async (p, lines) => {
  const s = await subtitle(p);
  return s && /তুমি|অপেক্ষা|বাড়ি/.test(s.lines.join()) && s.lines.length === (lines ?? s.lines.length) ? s : null;
};

test('the extension in a browser', async t => {
  await t.test('without a key it opens the settings', async () => {
    await tab.goto(site);
    const opened = context.waitForEvent('page');
    await toggle();
    const settings = await opened;
    await settings.waitForURL(/app\.html#settings/);
    assert.match((await state()).error, /API key/);
    await settings.fill('#key', ' KEY ');
    await shot(settings, 'settings');
    await settings.close();
  });

  await t.test('shows two lines over the video, no wider than its middle three quarters', async () => {
    await set({ key: 'KEY', source: 'hi' });
    await tab.bringToFront();
    await play(tab);
    await toggle();
    assert.equal((await state()).run?.title, 'Test movie', JSON.stringify(await state()));
    const s = await eventually('two lines', () => speech(tab, 2));
    assert(s.left >= 130 && s.right <= 870, JSON.stringify(s));
    assert(s.bottom <= 32 + 100 + 562, JSON.stringify(s));
    await shot(tab, 'video');
    assert.deepEqual(setups[0].inputAudioTranscription, { languageCodes: ['hi'] });
  });

  await t.test('hears the sound of the tab at the right speed', async () => {
    const sound = await eventually('two seconds of sound', () => heard.length >= 40 && Buffer.concat(heard.slice(-20)));
    let ups = 0, peak = 0;
    for (let i = 2; i < sound.length; i += 2) {
      const [a, b] = [sound.readInt16LE(i - 2), sound.readInt16LE(i)];
      if (a < 0 && b >= 0) ups++;
      peak = Math.max(peak, Math.abs(b));
    }
    const hertz = ups / (sound.length / 2 / 16000);
    assert(Math.abs(hertz - 440) < 8, `${hertz} Hz`);
    assert(peak > 500, `peak ${peak}`);
  });

  await t.test('is on top of a full screen player, where it can be dragged', async () => {
    await fullscreen(tab, tab, '#player', 1100, 700);
    const s = await eventually('subtitle on top', async () => { const now = await speech(tab, 2); return now?.onTop && now; });
    const [w, h] = await tab.evaluate(() => [innerWidth, innerHeight]);
    assert(s.bottom > h * 0.75 && s.bottom <= h && s.left >= w * 0.12 && s.right <= w * 0.88, JSON.stringify(s));
    await shot(tab, 'fullscreen');
    await leave(tab);
  });

  await t.test('is painted over a bare full screen video', async () => {
    await fullscreen(tab, tab, 'video', 1100, 700);
    await eventually('lime text', async () => await painted(tab) > 1000);
    await leave(tab);
    await eventually('back over the video', async () => { const s = await speech(tab, 2); return s?.onTop && s.bottom < 600; });
  });

  await t.test('is moved by dragging and resized with the wheel, and remembers both', async () => {
    const a = await eventually('subtitle', () => speech(tab, 2));
    const [x, y] = [(a.left + a.right) / 2, a.top + 12];
    await tab.mouse.move(x, y);
    await tab.mouse.down();
    await tab.mouse.move(x, y - 60);
    await tab.mouse.move(x, y - 120);
    const b = await subtitle(tab);
    assert(Math.abs(a.top - b.top - 120) < 4, JSON.stringify([a, b]));
    await tab.mouse.wheel(0, -500);
    await tab.mouse.up();
    const saved = await eventually('saved', async () => { const s = await ext.evaluate(() => chrome.storage.local.get(['size', 'pos'])); return s.size === 44 && s; });
    assert(saved.pos > 0.25, JSON.stringify(saved));
    assert((await subtitle(tab)).size > a.size);
  });

  await t.test('settings change a running subtitle', async () => {
    await set({ lines: 1, size: 34, pos: 0.1, shadow: 0 });
    await eventually('one line', async () => (await speech(tab, 1)) && !(await speech(tab, 2)));
    await set({ target: 'en', lines: 2, shadow: 5, showOriginal: true });
    await eventually('new language', () => setups.at(-1).generationConfig.translationConfig.targetLanguageCode === 'en');
    await eventually('original line', async () => (await subtitle(tab))?.lines[0]?.includes('हो?'));
    await shot(tab, 'original');
    await set({ showOriginal: false });
  });

  await t.test('goes on when the next page is opened in the same tab', async () => {
    await tab.goto(`${site}/next`);
    await play(tab);
    await eventually('subtitle on the next page', () => speech(tab));
    assert((await state()).run);
  });

  await t.test('works over an embedded player', async () => {
    await tab.goto(`${site}/embed`);
    const frame = tab.frames()[1];
    await play(frame);
    const s = await eventually('subtitle', () => speech(tab));
    assert(s.right <= 870, JSON.stringify(s));
    await fullscreen(tab, frame, 'video', 600, 110);
    await eventually('lime text', async () => await painted(tab) > 1000);
    await shot(tab, 'fullscreen_embed');
  });

  await t.test('stops completely', async () => {
    await shot(ext, 'popup_on');
    await toggle();
    assert.equal((await state()).run, null);
    assert.equal(await subtitle(tab), null);
    assert.equal(await ext.evaluate(() => chrome.offscreen.hasDocument()), false);
    const n = heard.length;
    await sleep(500);
    assert.equal(heard.length, n);
    await shot(ext, 'popup');
  });

  await t.test('can be started again and stops with its tab', async () => {
    const other = await context.newPage();
    await tab.goto('about:blank');
    await other.goto(site);
    await toggle();
    assert((await state()).run, JSON.stringify(await state()));
    await other.close();
    await eventually('stopped', async () => !(await state()).run);
  });

  await t.test('history has the lines, and can be deleted', async () => {
    const h = await context.newPage();
    await h.goto(`chrome-extension://${id}/app.html#history`);
    await h.locator('#list button').first().waitFor();
    await shot(h, 'history');
    await h.locator('#list button').last().click();
    await h.getByText('তোমার জন্যই এখানে').first().waitFor();
    await shot(h, 'lines');
    await h.click('#back');
    await h.locator('#list button').first().waitFor();
    h.on('dialog', d => d.accept());
    await h.click('#remove');
    await h.locator('#empty').waitFor();
    await h.close();
  });

  await t.test('the settings page saves', async () => {
    const p = await context.newPage();
    await p.goto(`chrome-extension://${id}/app.html#settings`);
    await p.getByText('1 লাইন').click();
    await p.locator('#shadow').fill('0');
    assert.deepEqual(await ext.evaluate(() => chrome.storage.local.get(['lines', 'shadow'])), { lines: 1, shadow: 0 });
    await p.getByText('2 লাইন').click();
    await p.locator('#shadow').fill('5');
    await p.locator('#showOriginal').click();
    await p.fill('#key', 'KEY');
    await shot(p, 'settings_on');
    await p.close();
  });
});
