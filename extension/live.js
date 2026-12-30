import { GEMINI, checkKey } from './common.js';

const MODELS = ['gemini-4-live-translate', 'gemini-3.5-live-translate-preview'];
const MAX_PENDING = 80; // 8 seconds of 100 ms chunks
const MAX_QUEUED_BYTES = 400_000;
const REJECTED = [400, 404, 1003, 1007, 1008];

/**
 * Streams 16 kHz mono PCM to Gemini Live, which listens and translates. Gemini closes sessions
 * after a while, so this reconnects by itself and keeps the sound from the gap.
 * on: { ready(), original(text), translated(text), reconnecting(attempt), fatal(message) }
 */
export class LiveTranslator {
  constructor({ key, source, target }, on, { base = GEMINI, firstRetryMs = 150 } = {}) {
    Object.assign(this, { key, source, target, on, base, firstRetryMs });
    // Tried in order when Gemini rejects the setup itself (model retired, language hint unsupported).
    this.variants = MODELS.flatMap(model => source ? [{ model, hint: true }, { model, hint: false }] : [{ model, hint: false }]);
    this.variant = 0;
    this.pending = [];
    this.failures = 0;
    this.connect();
  }

  send(pcm) {
    if (this.stopped) return;
    if (this.ready && this.socket.bufferedAmount < MAX_QUEUED_BYTES) this.socket.send(audioMessage(pcm));
    else {
      this.pending.push(pcm);
      if (this.pending.length > MAX_PENDING) this.pending.shift();
    }
  }

  stop() {
    this.stopped = true;
    clearTimeout(this.retry);
    this.socket?.close();
    this.socket = null;
  }

  setup({ model, hint }) {
    return JSON.stringify({ setup: {
      model: `models/${model}`,
      generationConfig: {
        responseModalities: ['AUDIO'],
        translationConfig: { targetLanguageCode: this.target, echoTargetLanguage: true },
      },
      inputAudioTranscription: hint ? { languageCodes: [this.source] } : {},
      outputAudioTranscription: {},
    } });
  }

  connect() {
    this.ready = false;
    // A browser cannot set headers on a WebSocket; Google's own browser code passes the key like this too.
    const ws = new WebSocket(`${this.base.replace(/^http/, 'ws')}/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=${encodeURIComponent(this.key)}`);
    ws.binaryType = 'arraybuffer'; // Gemini sends its JSON in binary frames
    this.socket = ws;
    // Events of a socket that was already replaced are ignored.
    ws.onopen = () => { if (ws === this.socket) ws.send(this.setup(this.variants[this.variant])); };
    ws.onmessage = e => { if (ws === this.socket) this.handle(ws, typeof e.data === 'string' ? e.data : new TextDecoder().decode(e.data)); };
    ws.onclose = e => { if (ws === this.socket) this.lost(e.code, e.reason); };
  }

  handle(ws, text) {
    const msg = JSON.parse(text);
    if (msg.setupComplete) {
      this.ready = true;
      for (const pcm of this.pending.splice(0)) ws.send(audioMessage(pcm));
      this.on.ready();
    }
    const content = msg.serverContent;
    if (content) {
      this.failures = 0;
      if (content.inputTranscription?.text) this.on.original(content.inputTranscription.text);
      if (content.outputTranscription?.text) this.on.translated(content.outputTranscription.text);
    }
    if (msg.goAway && !this.stopped) {
      // The server is about to hang up: move to a fresh session now.
      this.connect();
      ws.close();
    }
  }

  async lost(code, reason) {
    const duringSetup = !this.ready;
    this.socket = null;
    this.ready = false;
    const lower = reason.toLowerCase();
    const detail = `(${code} ${reason})`;
    if (/api.key|permission/.test(lower)) return this.fatal(BAD_KEY);
    if (/quota|billing|credits/.test(lower)) return this.fatal(`Gemini লিমিট শেষ। পরে চেষ্টা করুন বা বিলিং চালু করুন। ${detail}`);
    if (duringSetup && REJECTED.includes(code)) {
      if (++this.variant >= this.variants.length) return this.fatal(`Gemini অনুরোধ নেয়নি। ${detail}`);
      return this.connect();
    }
    this.on.reconnecting(++this.failures);
    // A browser does not tell why a connection was refused, so ask in another way.
    if (duringSetup && this.failures === 2 && await checkKey(this.key, this.base) === 'bad' && !this.stopped) return this.fatal(BAD_KEY);
    if (!this.stopped) this.retry = setTimeout(() => this.connect(), this.firstRetryMs << Math.min(this.failures - 1, 4));
  }

  fatal(message) {
    this.stop();
    this.on.fatal(message);
  }
}

const BAD_KEY = 'API key কাজ করছে না। সেটিংসে গিয়ে key ঠিক আছে কিনা দেখুন।';

function audioMessage(pcm) {
  const data = btoa(String.fromCharCode(...new Uint8Array(pcm)));
  return JSON.stringify({ realtimeInput: { audio: { mimeType: 'audio/pcm;rate=16000', data } } });
}
