// The subtitle on the page: over the biggest video, also in full screen. Drag moves it, the mouse wheel changes its size.
(() => {
  globalThis.liveSubtitle?.remove();

  const FONT = 'LiveSubtitleHind';
  const HIDE_MS = 5000;
  const WIDTH = 0.74; // of the video, like the captions of video sites
  const LINE = 1.45;
  let look = { lines: 2, size: 34, shadow: 5, showOriginal: false, pos: 0.1 };
  let area, px, original = '', whole = null, isMessage = false, hideTimer, rollTimer, placeTimer, saveTimer, drag = null;

  const make = (parent, style) => {
    const e = document.createElement('div');
    e.style.cssText = style; // through the style object, which a page's security policy allows
    parent.append(e);
    return e;
  };
  // A popover is drawn above everything, also above a video in full screen.
  const host = document.createElement('div');
  host.popover = 'manual';
  host.style.cssText = 'all:initial;position:fixed;inset:auto;margin:0;padding:0;border:0;background:none;overflow:visible;pointer-events:none;width:auto;height:auto;max-width:none;max-height:none';
  const root = host.attachShadow({ mode: 'open' });
  const box = make(root, 'position:relative;text-align:center;white-space:nowrap;user-select:none');
  const halo = make(box, 'position:absolute;inset:0');
  const text = make(box, 'position:relative');
  halo.ariaHidden = 'true';

  const canvas = document.createElement('canvas').getContext('2d');
  const fill = t => {
    canvas.font = `600 ${px}px ${FONT}, sans-serif`;
    return canvas.measureText(t).width / (area.width * WIDTH);
  };
  const roller = new CaptionRoller(fill);

  // As bytes, so that the page's security policy has no say in it.
  fetch(chrome.runtime.getURL('fonts/hind_semibold.ttf')).then(r => r.arrayBuffer())
    .then(bytes => new FontFace(FONT, bytes, { weight: '600' }).load())
    .then(font => { document.fonts.add(font); layout(true); })
    .catch(() => {}); // the system font will do

  /** Where the movie is: the video that can be heard, else the biggest video or embedded player, else the whole window. */
  function findArea() {
    const all = { left: 0, top: 0, width: innerWidth, height: innerHeight };
    if (document.fullscreenElement) return all;
    const seen = [...document.querySelectorAll('video, iframe')].map(e => {
      const r = e.getBoundingClientRect();
      const left = Math.max(0, r.left), top = Math.max(0, r.top);
      const width = Math.min(innerWidth, r.right) - left, height = Math.min(innerHeight, r.bottom) - top;
      return { left, top, width, height, heard: e.localName === 'video' && !e.paused && !e.muted };
    }).filter(r => r.width >= 240 && r.height >= 120);
    const heard = seen.filter(r => r.heard);
    return (heard.length ? heard : seen).sort((a, b) => b.width * b.height - a.width * a.height)[0] ?? all;
  }

  function layout(force) {
    area = findArea();
    const size = Math.round(look.size * Math.min(2, Math.max(0.55, area.width / 1280)) * 10) / 10;
    const key = `${size} ${Math.round(area.width)}`;
    if (force || layout.key !== key) {
      layout.key = key;
      px = size;
      box.style.font = `600 ${px}px/${LINE} ${FONT}, sans-serif`;
      box.style.width = `${area.width * WIDTH}px`;
      const s = look.shadow * px / 24;
      halo.style.cssText += look.shadow
        ? `;display:block;color:#000;-webkit-text-stroke:${s * 1.1}px #000;stroke-linejoin:round;filter:blur(${1 + s * 0.35}px);opacity:${Math.min(1, 0.47 + look.shadow * 0.028)}`
        : ';display:none';
      roller.maxLines = look.lines;
      roller.refit();
      draw();
    }
    host.style.left = `${area.left + area.width * (1 - WIDTH) / 2}px`;
    // Never above the top edge of the video.
    const bottom = Math.min(look.pos * area.height, Math.max(0, area.height - host.offsetHeight));
    host.style.bottom = `${innerHeight - area.top - area.height + bottom}px`;
  }

  function draw() {
    const wrapped = whole === null ? roller.lines : CaptionRoller.wrap(whole, fill);
    for (const layer of [halo, text]) {
      layer.replaceChildren();
      const line = (t, style) => {
        const row = make(layer, '');
        const span = document.createElement('span');
        span.textContent = t;
        span.style.cssText = `${style};display:inline-block;max-width:100%;overflow-wrap:anywhere`;
        if (layer === text) span.style.cssText += ';pointer-events:auto;cursor:grab;touch-action:none';
        row.append(span);
        return span;
      };
      if (look.showOriginal && original && !isMessage) {
        // One line; its end is what is being said now.
        let shown = original;
        while (shown.length > 1 && fill(`…${shown}`) * 0.7 > 1) shown = shown.slice(Math.max(1, Math.ceil(shown.length * 0.05)));
        line(shown === original ? shown : `…${shown.trim()}`, `font-size:0.7em;${layer === text ? 'color:#f2f2f2' : ''}`);
      }
      wrapped.forEach(t => line(t, layer === text ? 'color:#c6ff00' : ''));
      // Keep the room of all lines, so that the first one does not jump when the second one comes.
      for (let i = wrapped.length; i < look.lines; i++) make(layer, `height:${LINE}em`);
    }
  }

  /**
   * In full screen the browser lets the mouse reach only what is inside the full screen element,
   * so live in there. A bare video or an embedded player cannot hold it: then it is seen, but not dragged.
   */
  function open() {
    const full = document.fullscreenElement;
    const parent = full && !['video', 'iframe'].includes(full.localName) ? full : document.documentElement;
    if (host.parentNode !== parent) parent.append(host); // moving it closes it
    if (!host.matches(':popover-open')) host.showPopover();
  }

  function show(ms) {
    open();
    layout();
    draw();
    placeTimer ??= setInterval(layout, 200); // follows scrolling and resizing
    clearTimeout(hideTimer);
    if (!drag) hideTimer = setTimeout(hide, ms);
  }

  function hide() {
    clearInterval(placeTimer);
    placeTimer = null;
    if (host.isConnected && host.matches(':popover-open')) host.hidePopover();
  }

  function roll() {
    if (roller.tick(performance.now())) {
      whole = null;
      isMessage = false;
      show(HIDE_MS);
    }
    if (roller.idle) {
      clearInterval(rollTimer);
      rollTimer = null;
    }
  }

  function message(t, ms) {
    roller.clear();
    whole = t;
    isMessage = true;
    show(ms);
  }

  function saveLook() {
    clearTimeout(saveTimer);
    saveTimer = setTimeout(() => {
      saveTimer = null;
      chrome.runtime.sendMessage({ to: 'background', type: 'look', look: { size: look.size, pos: look.pos } }).catch(() => {});
    }, 400);
  }

  text.addEventListener('pointerdown', e => {
    e.preventDefault();
    drag = { y: e.clientY, pos: Math.min(look.pos, 1 - host.offsetHeight / area.height) };
    text.setPointerCapture(e.pointerId);
    clearTimeout(hideTimer);
  });
  text.addEventListener('pointermove', e => {
    if (!drag) return;
    look.pos = Math.max(0, Math.min(1 - host.offsetHeight / area.height, drag.pos + (drag.y - e.clientY) / area.height));
    layout();
  });
  for (const type of ['pointerup', 'pointercancel']) text.addEventListener(type, () => {
    if (!drag) return;
    drag = null;
    saveLook();
    hideTimer = setTimeout(hide, HIDE_MS);
  });
  let turned = 0;
  text.addEventListener('wheel', e => {
    e.preventDefault();
    turned -= e.deltaMode ? e.deltaY * 30 : e.deltaY;
    const steps = Math.trunc(turned / 50);
    if (!steps) return;
    turned -= steps * 50;
    look.size = Math.max(16, Math.min(70, look.size + steps));
    layout(true);
    saveLook();
  }, { passive: false });

  // What enters full screen later is drawn above, so the subtitle has to enter once more.
  const onFullscreen = () => {
    if (!host.isConnected || !host.matches(':popover-open')) return;
    host.hidePopover();
    open();
    layout(true);
  };
  document.addEventListener('fullscreenchange', onFullscreen);

  const onMessage = (m, _, answer) => {
    if (m.type === 'ping') answer(true);
    else if (m.type === 'look') {
      if (drag || saveTimer) return; // the page is ahead of the saved settings
      look = m.look;
      layout(true);
    } else if (m.type === 'message') message(m.text, m.ms);
    else if (m.type === 'caption') {
      original = m.original;
      roller.add(m.text, performance.now());
      rollTimer ??= setInterval(roll, 50);
    } else if (m.type === 'stop') {
      if (!m.text) return globalThis.liveSubtitle.remove();
      message(m.text, 10_000);
      setTimeout(globalThis.liveSubtitle.remove, 10_000);
    }
  };
  chrome.runtime.onMessage.addListener(onMessage);

  globalThis.liveSubtitle = {
    remove() {
      clearInterval(rollTimer);
      clearTimeout(hideTimer);
      hide();
      host.remove();
      document.removeEventListener('fullscreenchange', onFullscreen);
      chrome.runtime?.onMessage?.removeListener(onMessage);
    },
  };
  layout(true);
})();
