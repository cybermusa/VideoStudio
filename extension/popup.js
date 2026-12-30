import { SOURCES, TARGETS, load, save } from './common.js';
import { icons } from './icons.js';

const $ = id => document.getElementById(id);
const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
const settings = await load();
icons();

for (const [id, list] of [['source', SOURCES], ['target', TARGETS]]) {
  $(id).append(...list.map(([code, name]) => new Option(name.split(' (')[0], code)));
  $(id).value = settings[id];
  $(id).onchange = () => save({ [id]: $(id).value });
}
for (const page of ['history', 'settings']) $(page).onclick = () => { chrome.tabs.create({ url: `app.html#${page}` }); close(); };

async function show() {
  const { run, error } = await chrome.storage.session.get(['run', 'error']);
  $('power').className = run ? 'on' : '';
  $('power').ariaLabel = run ? 'বন্ধ করুন' : 'চালু করুন';
  $('state').textContent = run ? 'সাবটাইটেল চলছে' : 'চালু করুন';
  $('hint').className = !run && error ? 'hint red' : 'hint';
  $('hint').textContent = run ? (run.tabId === tab?.id ? 'বন্ধ করতে আবার চাপুন' : `অন্য ট্যাবে চলছে: ${run.title}`)
    : error || 'ভিডিওর পাতায় এসে একবার চাপুন';
}
$('power').onclick = async () => {
  $('power').disabled = true;
  await chrome.runtime.sendMessage({ to: 'background', type: 'toggle', tabId: tab.id });
  $('power').disabled = false;
};
chrome.storage.session.onChanged.addListener(show);
show();
