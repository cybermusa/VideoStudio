// A plain script, because it is also injected into web pages.
(() => {
  const WORD_MS = 500, PHRASE_MS = 450, EXTEND_MS = 250, FRESH_MS = 2500, SENTENCE_FILL = 0.45;
  const ends = text => '.?!।؟？！。…'.includes(text.at(-1));
  const join = (line, word) => !line || word.glue ? line + word.text : `${line} ${word.text}`;

  /**
   * Turns streamed text into at most maxLines steady subtitle lines, the way video sites do it:
   * a line appears as a phrase, is never re-wrapped, and moves up when the next one needs room.
   * Text that arrives in a burst waits its turn, so nothing is skipped.
   * fill(text) tells how much of the available width a text takes (1 = all of it).
   */
  globalThis.CaptionRoller = class {
    constructor(fill) {
      this.fill = fill;
      this.maxLines = 2;
      this.changedAt = this.rolledAt = -1e9;
      this.clear();
    }

    get idle() { return !this.queue.length && !this.tail; }

    clear() {
      this.queue = [];
      this.lines = [];
      this.tail = ''; // a word that may not be complete yet
      this.glueNext = this.open = false; // open: the last line can still take words
    }

    add(text, now) {
      for (const c of text) {
        if (/\s/.test(c)) {
          this.push(now);
          this.glueNext = false;
        } else {
          if (!this.tail) this.tailAt = now;
          this.tail += c;
        }
      }
      if (this.tail && ends(this.tail)) this.push(now);
    }

    push(now) {
      if (!this.tail) return;
      this.queue.push({ text: this.tail, glue: this.glueNext, at: now });
      this.tail = '';
      this.glueNext = true;
    }

    /** Wraps what is on screen again, after the size or maxLines changed. */
    refit() {
      this.lines = CaptionRoller.wrap(this.lines.join(' '), this.fill).slice(-this.maxLines);
    }

    /** Returns true when lines changed. */
    tick(now) {
      if (this.tail && now - this.tailAt >= WORD_MS) this.push(now);
      const first = this.queue[0];
      if (!first) return false;
      if (this.lines.length && now - this.changedAt >= FRESH_MS) {
        this.lines = [];
        this.open = false;
      }
      if (!this.lines.length || (this.open && this.fill(join(this.lines.at(-1), first)) > 1)) this.open = false;

      let line = this.open ? this.lines.at(-1) : '';
      let used = 0, full = false, ended = false;
      for (const word of this.queue) {
        const longer = join(line, word);
        if (line && this.fill(longer) > 1) { full = true; break; }
        line = longer;
        used++;
        if (ends(line) && this.fill(line) >= SENTENCE_FILL) { ended = true; break; }
      }
      if (!full && !ended && now - first.at < PHRASE_MS) return false;
      if (this.open) {
        if (now - this.changedAt < EXTEND_MS) return false;
        this.lines = [...this.lines.slice(0, -1), line];
      } else {
        if (this.lines.length >= this.maxLines) {
          if (now - this.rolledAt < this.dwell()) return false;
          // With a single line, the words added last disappear with it: leave time to read them too.
          if (this.maxLines === 1 && now - this.changedAt < this.dwell() / 2) return false;
        }
        this.lines = [...this.lines, line].slice(-this.maxLines);
        this.rolledAt = now;
      }
      this.queue.splice(0, used);
      this.open = !ended;
      this.changedAt = now;
      return true;
    }

    /** Reading time for a line; shorter when much is waiting, so the subtitle does not fall behind. */
    dwell() {
      const waiting = this.queue.reduce((n, w) => n + w.text.length + 1, 0);
      return waiting > 160 ? 500 : waiting > 70 ? 900 : 1300;
    }

    /** Plain wrapping, for messages. */
    static wrap(text, fill) {
      return text.split('\n').flatMap(part => {
        const out = [];
        for (const word of part.split(' ').filter(Boolean)) {
          if (out.length && fill(`${out.at(-1)} ${word}`) <= 1) out[out.length - 1] += ` ${word}`;
          else out.push(word);
        }
        return out;
      });
    }
  };
})();
