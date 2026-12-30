import { DOWNLOADS, checkKey, load, save } from './common.js';
import { sessions, linesOf, removeSession, removeAll } from './db.js';
import { icons } from './icons.js';

const $ = id => document.getElementById(id);
const version = chrome.runtime.getManifest().version;
let settings;
icons();

// ---- settings

function showLook() {
  document.querySelector(`[name=lines][value="${settings.lines}"]`).checked = true;
  $('size').value = $('sizeValue').textContent = settings.size;
  $('shadow').value = settings.shadow;
  $('shadowValue').textContent = settings.shadow || 'বন্ধ';
  $('showOriginal').checked = settings.showOriginal;

  const px = settings.size * 0.8; // roughly how it looks on a video in a window
  $('preview').style.fontSize = `${px}px`;
  const words = ['তুমি কোথায় যাচ্ছ?', 'আমি বাড়ি ফিরছি।'].slice(0, settings.lines);
  for (const layer of $('preview').firstElementChild.children) {
    layer.replaceChildren(...words.map(w => Object.assign(document.createElement('div'), { textContent: w })));
    if (settings.showOriginal) layer.prepend(Object.assign(document.createElement('small'), { textContent: 'Where are you going?' }));
  }
  const s = settings.shadow * px / 24;
  const halo = $('preview').querySelector('.halo');
  halo.hidden = !settings.shadow;
  halo.style.cssText = `-webkit-text-stroke:${s * 1.1}px #000;filter:blur(${1 + s * 0.35}px);opacity:${Math.min(1, 0.47 + settings.shadow * 0.028)}`;
}
function change(values) {
  Object.assign(settings, values);
  showLook();
  save(values);
}
for (const radio of document.querySelectorAll('[name=lines]')) radio.onchange = () => change({ lines: +radio.value });
$('size').oninput = () => change({ size: +$('size').value });
$('shadow').oninput = () => change({ shadow: +$('shadow').value });
$('showOriginal').onchange = () => change({ showOriginal: $('showOriginal').checked });

$('showKey').onclick = () => { $('key').type = $('key').type === 'password' ? 'text' : 'password'; };
$('keyForm').onsubmit = async e => {
  e.preventDefault();
  const status = (text, color) => Object.assign($('keyStatus'), { textContent: text, className: `below ${color}`, hidden: false });
  const key = $('key').value.trim();
  await save({ key });
  if (!key) return status('আগে key বসান', 'red');
  status('দেখছি…', 'hint');
  const result = await checkKey(key);
  if (result === 'good') status('✓ key ঠিক আছে, সেভ হয়েছে', 'lime');
  else if (result === 'bad') status('✗ এই key কাজ করছে না। আবার কপি করে বসান।', 'red');
  else status('সেভ হয়েছে, কিন্তু এখন যাচাই করা গেল না। ইন্টারনেট দেখে আবার চেষ্টা করুন।', 'red');
};

async function checkUpdate() {
  $('version').textContent = `ভার্সন ${version}`;
  try {
    const latest = await (await fetch(`${DOWNLOADS}extension.json`, { cache: 'no-cache' })).json();
    const newer = latest.version.localeCompare(version, undefined, { numeric: true }) > 0;
    if (!latest.url.startsWith(DOWNLOADS)) throw new Error('unexpected address');
    $('updateText').textContent = newer ? `নতুন ভার্সন ${latest.version} এসেছে। ${latest.notes} ডাউনলোড করে আগের ফোল্ডারের ফাইলগুলোর উপর বসিয়ে দিন, তারপর দ্বিতীয় বাটনটা চাপুন।` : 'এটাই সবচেয়ে নতুন';
    $('download').href = latest.url;
    $('update').hidden = !newer;
  } catch {
    $('updateText').textContent = 'নতুন ভার্সন আছে কিনা এখন দেখা গেল না';
  }
}
$('reload').onclick = () => chrome.runtime.reload();

async function showSettings() {
  settings = await load();
  $('key').value = settings.key;
  showLook();
  const [command] = await chrome.commands.getAll().then(all => all.filter(c => c.name === 'toggle'));
  $('shortcut').textContent = command?.shortcut || 'Alt+Shift+L';
  checkUpdate();
}
// The subtitle can also be resized on the video itself.
chrome.storage.local.onChanged.addListener(changes => {
  if (!settings || document.hasFocus()) return;
  for (const [name, { newValue }] of Object.entries(changes)) if (newValue !== undefined) settings[name] = newValue;
  showLook();
});

// ---- history

const day = at => new Date(at).toLocaleString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', hour: 'numeric', minute: '2-digit', hour12: true });
const time = at => new Date(at).toLocaleTimeString('en-GB', { hour: 'numeric', minute: '2-digit', second: '2-digit', hour12: true });

function card(tag, rows, onclick) {
  const li = document.createElement('li');
  const box = Object.assign(document.createElement(tag), { className: 'card', onclick });
  box.append(...rows.filter(([t]) => t).map(([textContent, className]) => Object.assign(document.createElement('div'), { textContent, className })));
  li.append(box);
  return li;
}

async function showHistory(id) {
  const all = await sessions();
  const one = all.find(s => s.id === id);
  if (id && !one) return location.replace('#history');
  const lines = one && await linesOf(id);
  $('historyTitle').textContent = one ? day(one.startedAt) : 'হিস্টোরি';
  $('historyTitle').style.fontSize = one ? '20px' : '';
  $('back').hidden = $('share').hidden = !one;
  $('remove').hidden = !all.length;
  $('empty').hidden = !!all.length;
  $('list').replaceChildren(...one
    ? lines.map(l => card('div', [[time(l.at), 'lime hint'], [l.translated, ''], [l.original, 'hint']]))
    : all.map(s => card('button', [[s.title, ''], [day(s.startedAt), 'hint'], [`${s.languages}  •  ${s.count} লাইন`, 'hint']], () => { location.hash = `history/${s.id}`; })));

  $('remove').onclick = async () => {
    if (!confirm(one ? 'এই হিস্টোরি মুছে ফেলবেন?' : 'সব হিস্টোরি মুছে ফেলবেন? আর ফেরত আনা যাবে না।')) return;
    if (one) {
      await removeSession(id);
      location.hash = 'history';
    } else {
      await removeAll();
      showHistory();
    }
  };
  $('share').onclick = () => {
    const text = lines.map(l => `[${time(l.at)}] ${l.translated}`).join('\r\n');
    const url = URL.createObjectURL(new Blob(['\ufeff', text], { type: 'text/plain' }));
    Object.assign(document.createElement('a'), { href: url, download: `Live Subtitle ${new Date(one.startedAt).toISOString().slice(0, 10)}.txt` }).click();
    setTimeout(() => URL.revokeObjectURL(url), 60_000);
  };
}
$('back').onclick = () => { location.hash = 'history'; };

function route() {
  const [page, id] = location.hash.slice(1).split('/');
  const history = page === 'history';
  $('historyPage').hidden = !history;
  $('settingsPage').hidden = history;
  for (const a of document.querySelectorAll('nav a')) a.toggleAttribute('aria-current', (a.hash === '#history') === history);
  document.title = `${history ? 'হিস্টোরি' : 'সেটিংস'} | Live Subtitle`;
  scrollTo(0, 0);
  if (history) showHistory(Number(id) || 0);
  else showSettings();
}
addEventListener('hashchange', route);
route();
