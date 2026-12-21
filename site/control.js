// "Try it": the picture in the page is live, the phone beside it does the same at half size
(() => {
  const box = document.getElementById('try');
  if (!box) return;
  const live = document.getElementById('live'), echo = document.getElementById('echo'), said = document.getElementById('said');
  const APPS = [['Notes', '#ffd9b0'], ['Photos', '#7cc0d8'], ['Music', '#b9d3e0'], ['Maps', '#f7d9b8'], ['Clock', '#c9c3c4'], ['Mail', '#7fa9c4']];
  const SHADES = ['#2c6c93', '#6d9cb0', '#0d4163', '#7cc0d8', '#f7d9b8', '#155272'];
  const tiles = '<div>' + Array.from({length: 36}, (_, i) => `<span style="background:${SHADES[i * 5 % 6]}"></span>`).join('') + '</div>';
  let app = 'home', text = '', scroll = 0;

  const draw = (scr, isLive) => {
    scr.className = 'scr ' + app;
    if (app === 'home') {
      const tag = isLive ? 'button type="button"' : 'span class="app"';
      scr.innerHTML = '<div class="apps">' + APPS.map(([name, color]) =>
        `<${tag} data-app="${name.toLowerCase()}"><i style="background:${color}">${name[0]}</i>${name}</${tag.split(' ')[0]}>`).join('') + '</div>';
    } else if (app === 'notes') {
      scr.innerHTML = '<div class="app-in notes"><b>Notes</b><small>Type on your keyboard</small>'
        + (isLive ? '<input aria-label="Note" placeholder="Shopping: milk, bread…">' : '<div class="typed"></div>') + '</div>';
      if (isLive) scr.querySelector('input').value = text; else scr.querySelector('.typed').textContent = text;
    } else {
      scr.innerHTML = `<div class="app-in photos"><b>Photos</b><small>Drag up and down to scroll</small><div class="tiles">${tiles}</div></div>`;
    }
  };
  const show = (next, caption) => {
    app = next; scroll = 0;
    draw(live, true); draw(echo, false);
    said.textContent = caption;
    const input = live.querySelector('input');
    if (input) input.focus({preventScroll: true});
  };
  const slide = () => { for (const s of [live, echo]) { const t = s.querySelector('.tiles div'); if (t) t.style.transform = `translateY(${scroll}px)`; } };

  // Every press shows on the phone where it landed
  live.addEventListener('pointerdown', e => {
    const r = live.getBoundingClientRect(), x = (e.clientX - r.left) * 300 / r.width, y = (e.clientY - r.top) * 560 / r.height;
    for (const s of [live, echo]) {
      const ring = document.createElement('span');
      ring.className = 'rip';
      ring.style.cssText = `left:${x}px;top:${y}px`;
      s.append(ring);
      setTimeout(() => ring.remove(), 650);
    }
    if (e.target.closest('.tiles')) live.setPointerCapture(e.pointerId);
  });
  live.addEventListener('pointermove', e => {
    if (app !== 'photos' || !e.buttons) return;
    scroll = Math.max(-420, Math.min(0, scroll + e.movementY));
    slide();
    said.textContent = 'Drag in the page, the phone scrolls';
  });
  live.addEventListener('click', e => {
    const b = e.target.closest('[data-app]');
    if (b && b.dataset.app === 'notes') show('notes', 'Type, and it appears on the phone');
    else if (b && b.dataset.app === 'photos') show('photos', 'Drag in the page, the phone scrolls');
    else if (b) said.textContent = 'Try Notes or Photos';
  });
  live.addEventListener('input', e => {
    text = e.target.value;
    echo.querySelector('.typed').textContent = text;
    said.textContent = text ? 'Typed on the phone, letter by letter' : 'Type, and it appears on the phone';
  });
  box.querySelector('.keys').addEventListener('click', e => { if (e.target.dataset.go) show('home', 'Click an app in the page'); });

  show('home', 'Click an app in the page');
  box.hidden = false;
  document.getElementById('still').hidden = true;
  document.documentElement.classList.add('live');
})();
