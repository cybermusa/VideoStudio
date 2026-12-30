const MIN_SENTENCE = 12;
const MAX_LINE = 110;
const HARD_MAX = 160;
const IDLE_MS = 2500;

/** Joins the small pieces Gemini streams into lines for the history. */
export class LineBuilder {
  constructor(onLine) {
    this.onLine = onLine;
    this.original = this.translated = '';
  }

  addOriginal(text) { this.original += text; }

  addTranslated(text, now) {
    this.translated += text;
    this.lastAt = now;
    const line = this.translated.trim();
    if ((line.length >= MIN_SENTENCE && /[.?!।？！。…]$/.test(line)) || (line.length >= MAX_LINE && /\s$/.test(text)) || line.length >= HARD_MAX) this.flush();
  }

  flushIfIdle(now) {
    if (this.translated && now - this.lastAt >= IDLE_MS) this.flush();
  }

  flush() {
    const [original, translated] = [this.original.trim(), this.translated.trim()];
    this.original = this.translated = '';
    if (translated) this.onLine(original, translated);
  }
}
