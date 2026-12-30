import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { once } from 'node:events';
import { WebSocketServer } from 'ws';
import { LiveTranslator } from '../live.js';
import { LineBuilder } from '../lines.js';
import { checkKey } from '../common.js';
import '../roller.js';

// ---- subtitle lines

/** Plays [[time, text], ...] and returns every screen that was shown. */
function play(pieces, { until = 60_000, maxLines = 2 } = {}) {
  const r = new CaptionRoller(t => t.length / 30);
  r.maxLines = maxLines;
  const screens = [], left = [...pieces];
  for (let now = 0; now < until; now += 50) {
    while (left.length && left[0][0] <= now) r.add(left.shift()[1], now);
    if (r.tick(now)) screens.push({ now, lines: r.lines });
  }
  return screens;
}

for (const maxLines of [1, 2]) test(`a burst is shown completely in ${maxLines} steady line(s)`, () => {
  const text = Array.from({ length: 60 }, (_, i) => `word${i}`).join(' ');
  const screens = play([[0, text]], { maxLines }).map(s => s.lines);
  assert(screens.every(s => s.length <= maxLines && s.every(l => l.length <= 30)));
  const seen = [...new Set(screens.flat())];
  assert.equal(seen.filter(l => !seen.some(o => o !== l && o.startsWith(l))).join(' '), text);
});
test('pieces of a word are joined', () => assert.deepEqual(play([[0, 'হ্যা'], [100, 'লো বন্ধু'], [200, '।']], { until: 3000 }).at(-1).lines, ['হ্যালো বন্ধু।']));
test('a new scene starts clean', () => assert.deepEqual(play([[0, 'First one here. '], [6000, 'Second one here.']], { until: 9000 }).at(-1).lines, ['Second one here.']));
test('short text appears quickly', () => assert.equal(play([[0, 'Yes. ']])[0].now, 450));
test('wrap keeps everything', () => assert.deepEqual(CaptionRoller.wrap('aaa bbb ccc', t => t.length / 8), ['aaa bbb', 'ccc']));

test('history lines end with a sentence or a pause', () => {
  const got = [];
  const b = new LineBuilder((o, t) => got.push([o, t]));
  b.addOriginal('तुम कहाँ जा रहे हो?');
  b.addTranslated('তুমি কোথায় ', 0);
  b.addTranslated('যাচ্ছ?', 100);
  b.addTranslated('আমি বাড়ি যাচ্ছি', 200);
  b.flushIfIdle(1000);
  assert.equal(got.length, 1);
  b.flushIfIdle(3000);
  assert.deepEqual(got, [['तुम कहाँ जा रहे हो?', 'তুমি কোথায় যাচ্ছ?'], ['', 'আমি বাড়ি যাচ্ছি']]);
});

// ---- Gemini

const READY = { setupComplete: {} };
const normal = (m, send) => m.setup ? send(READY) : send({ serverContent: { inputTranscription: { text: 'नमस्ते' }, outputTranscription: { text: 'হ্যালো' } } });

/** Each connection is handled by the next of sessions: (message, send, ws) => ... */
async function run(t, sessions, settings = { key: 'K&Y', source: 'hi', target: 'bn' }, http = 200) {
  const server = createServer((_, res) => res.writeHead(http).end('{}'));
  const wss = new WebSocketServer({ noServer: true });
  const got = [], urls = [], events = [];
  server.on('upgrade', (req, socket, head) => {
    urls.push(req.url);
    const session = sessions.shift();
    if (!session) return socket.end('HTTP/1.1 403 Forbidden\r\n\r\n');
    wss.handleUpgrade(req, socket, head, ws => ws.on('message', data => {
      const m = JSON.parse(data);
      got.push(m);
      session(m, o => ws.send(Buffer.from(JSON.stringify(o))), ws); // binary, as Gemini does
    }));
  });
  await once(server.listen(0, '127.0.0.1'), 'listening');
  const log = name => x => events.push(x === undefined ? name : `${name}:${x}`);
  const translator = new LiveTranslator(settings, { ready: log('ready'), original: log('o'), translated: log('t'), reconnecting: log('again'), fatal: log('fatal') },
    { base: `http://127.0.0.1:${server.address().port}`, firstRetryMs: 5 });
  t.after(() => { translator.stop(); wss.clients.forEach(c => c.terminate()); server.close(); server.closeAllConnections(); });
  const until = async n => {
    for (let i = 0; events.length < n; i++) { assert(i < 400, `only ${events}`); await new Promise(r => setTimeout(r, 10)); }
    return events;
  };
  return { translator, got, urls, until };
}
const pcm = new Uint8Array([1, 2]).buffer;

test('translates, and keeps the sound from before the connection', async t => {
  const { translator, got, urls, until } = await run(t, [normal]);
  translator.send(pcm);
  assert.deepEqual(await until(3), ['ready', 'o:नमस्ते', 't:হ্যালো']);
  const { setup } = got[0];
  assert.equal(setup.model, 'models/gemini-4-live-translate');
  assert.equal(setup.generationConfig.translationConfig.targetLanguageCode, 'bn');
  assert.deepEqual(setup.inputAudioTranscription, { languageCodes: ['hi'] });
  assert.equal(got[1].realtimeInput.audio.data, 'AQI=');
  assert(urls[0].endsWith('?key=K%26Y'));
});
test('moves to a new session before the old one ends', async t => {
  const { translator, until } = await run(t, [(m, send) => { send(READY); send({ goAway: { timeLeft: '5s' } }); }, normal]);
  assert.deepEqual(await until(2), ['ready', 'ready']);
  translator.send(pcm);
  assert.equal((await until(4))[2], 'o:नमस्ते');
});
test('reconnects after a dropped connection', async t => {
  const { until } = await run(t, [(m, send, ws) => { send(READY); ws.close(1011, 'internal error'); }, normal]);
  assert.deepEqual(await until(3), ['ready', 'again:1', 'ready']);
});
test('tries the next model when the first is rejected', async t => {
  const no = (m, send, ws) => ws.close(1008, 'model is not found');
  const { got, until } = await run(t, [no, no, normal]);
  await until(1);
  assert.equal(got[2].setup.model, 'models/gemini-3.5-live-translate-preview');
});
for (const [name, code, reason, expected] of [
  ['a bad key', 1007, 'API key not valid. Please pass a valid API key.', /^fatal:API key/],
  ['a used up quota', 1011, 'You exceeded your current quota', /^fatal:Gemini লিমিট/]]) {
  test(`${name} stops`, async t => {
    const { until } = await run(t, [(m, send, ws) => ws.close(code, reason)]);
    assert.match((await until(1))[0], expected);
  });
}
test('a key refused without a reason is recognised', async t => {
  const { until } = await run(t, [], undefined, 403);
  assert.match((await until(3)).at(-1), /^fatal:API key/);
});
test('the key check tells the results apart', async t => {
  for (const [status, expected] of [[200, 'good'], [400, 'bad'], [503, 'unknown']]) {
    const server = createServer((_, res) => res.writeHead(status).end('{}'));
    await once(server.listen(0, '127.0.0.1'), 'listening');
    assert.equal(await checkKey('K', `http://127.0.0.1:${server.address().port}`), expected);
    server.close();
  }
  assert.equal(await checkKey('বাংলা'), 'bad');
});
