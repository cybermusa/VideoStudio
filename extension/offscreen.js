// Holds the sound of the tab while the subtitle runs. The service worker cannot do that itself.
import { LiveTranslator } from './live.js';
import { LineBuilder } from './lines.js';
import { newSession, addLine } from './db.js';
import { SOURCES, TARGETS, label } from './common.js';

const SILENT_CHUNKS = 30; // a paused movie costs nothing: stop sending after 3 s of silence
const BLOCKED_CHUNKS = 60;

let tabId, title, stream, player, listener, translator, session;
let spoke = false;
let work = Promise.resolve(); // history writes, in order
const lines = new LineBuilder((original, translated) => {
  const s = session;
  work = work.then(async () => addLine(await s, original, translated)).catch(console.warn);
});

const toTab = message => chrome.runtime.sendMessage({ to: 'background', type: 'tab', tabId, message }).catch(() => {});
const say = (text, ms) => toTab({ type: 'message', text, ms });
const end = error => chrome.runtime.sendMessage({ to: 'background', type: 'ended', error }).catch(() => {});

function translate(settings) {
  translator?.stop();
  lines.flush();
  spoke = false;
  session = newSession(title, `${label(SOURCES, settings.source)} → ${label(TARGETS, settings.target)}`);
  translator = new LiveTranslator(settings, {
    ready: () => { if (!spoke) say('প্রস্তুত। ভিডিও চালান।', 4000); },
    original: text => lines.addOriginal(text),
    translated: text => {
      spoke = true;
      toTab({ type: 'caption', text, original: lines.original.trim() });
      lines.addTranslated(text, performance.now());
    },
    // The first retry is nearly instant and routine: sessions have a time limit.
    reconnecting: attempt => { if (attempt > 1) say('সংযোগ কেটে গেছে, আবার চেষ্টা করছি…', 5000); },
    fatal: end,
  });
}

async function start(m) {
  ({ tabId, title } = m);
  stream = await navigator.mediaDevices.getUserMedia({ audio: { mandatory: { chromeMediaSource: 'tab', chromeMediaSourceId: m.streamId } } });
  stream.getAudioTracks()[0].onended = () => end('');
  // Chrome takes the sound away from the speakers while it is captured, so play it again.
  player = new AudioContext();
  player.createMediaStreamSource(stream).connect(player.destination);

  listener = new AudioContext({ sampleRate: 16000 });
  await listener.audioWorklet.addModule('pcm-worklet.js');
  const node = new AudioWorkletNode(listener, 'pcm', { channelCount: 1, channelCountMode: 'explicit' });
  let silent = 0;
  node.port.onmessage = ({ data: { pcm, peak } }) => {
    silent = peak === 0 ? silent + 1 : 0;
    if (silent < SILENT_CHUNKS) translator.send(pcm);
    if (silent === BLOCKED_CHUNKS) chrome.runtime.sendMessage({ to: 'background', type: 'silent', tabId }).catch(() => {});
    lines.flushIfIdle(performance.now());
  };
  translate(m.settings);
  listener.createMediaStreamSource(stream).connect(node).connect(listener.destination); // its output is silence
}

async function stop() {
  translator?.stop();
  lines.flush();
  stream?.getTracks().forEach(t => { t.onended = null; t.stop(); });
  await Promise.all([player?.close(), listener?.close(), work]);
}

chrome.runtime.onMessage.addListener((m, _, answer) => {
  if (m.to !== 'offscreen') return;
  const job = m.type === 'start' ? start(m) : m.type === 'stop' ? stop() : Promise.resolve(translate(m.settings));
  job.then(() => answer({}), e => answer({ error: String(e?.message ?? e) }));
  return true;
});
