// Collects 100 ms of sound at a time as 16-bit samples.
registerProcessor('pcm', class extends AudioWorkletProcessor {
  chunk = new Int16Array(1600);
  used = 0;
  peak = 0;
  process([input]) {
    const samples = input[0];
    // Nothing connected or nothing playing: time still passes.
    for (let i = 0; i < (samples?.length ?? 128); i++) {
      const v = Math.max(-1, Math.min(1, samples?.[i] ?? 0));
      this.chunk[this.used++] = v * 32767;
      this.peak = Math.max(this.peak, Math.abs(v));
      if (this.used === this.chunk.length) {
        this.port.postMessage({ pcm: this.chunk.buffer, peak: this.peak }, [this.chunk.buffer]);
        this.chunk = new Int16Array(1600);
        this.used = this.peak = 0;
      }
    }
    return true;
  }
});
