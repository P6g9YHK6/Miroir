// The map of the build (drawn from the code by ModuleMapTest), inlined so that pointing at a box
// lights up its whole path: what feeds it and what it reaches.
(() => {
  const box = document.getElementById('map');
  if (!box) return;
  const buttons = [...document.querySelectorAll('[data-map]')];

  function wire(svg) {
    const edges = [...svg.querySelectorAll('path[data-a]')].map(p => [p.dataset.a, p.dataset.b, p]);
    const nodes = [...svg.querySelectorAll('.n[data-k]')];
    function reach(k) {
      const fwd = new Set([k]), back = new Set([k]);
      for (let grew = true; grew;) {
        grew = false;
        for (const [a, b] of edges) {
          if (fwd.has(a) && !fwd.has(b)) { fwd.add(b); grew = true; }
          if (back.has(b) && !back.has(a)) { back.add(a); grew = true; }
        }
      }
      return new Set([...fwd, ...back]);
    }
    function show(k) {
      svg.classList.toggle('focus', !!k);
      if (!k) return;
      const on = reach(k);
      for (const n of nodes) n.classList.toggle('on', on.has(n.dataset.k));
      for (const [a, b, p] of edges) p.classList.toggle('on', on.has(a) && on.has(b));
    }
    for (const n of nodes) {
      n.tabIndex = 0;
      n.onmouseenter = n.onfocus = () => show(n.dataset.k);
      n.onmouseleave = n.onblur = () => show(null);
    }
  }

  async function load(src) {
    try {
      const text = await (await fetch(src)).text();
      box.innerHTML = text;
      wire(box.querySelector('svg'));
      marks(box.querySelector('svg'));
    } catch (e) { /* the picture stays as it is */ }
    for (const b of buttons) b.setAttribute('aria-pressed', String(b.dataset.map === src));
  }

  // What CI proved about each box (ci.json, from the last ten commits of main): a dot on every
  // box, and on a tap or Enter a card with those runs and the job behind the latest
  const ci = fetch('ci.json').then(r => r.ok ? r.json() : null).catch(() => null);
  const card = document.createElement('div');
  card.className = 'ci-card';
  card.hidden = true;
  box.after(card);
  const legend = document.querySelector('.ci-legend');
  const ago = date => {
    const h = Math.round((Date.now() - Date.parse(date)) / 36e5);
    return h < 1 ? 'less than an hour ago' : h < 48 ? h + ' h ago' : Math.round(h / 24) + ' days ago';
  };
  async function marks(svg) {
    const data = await ci;
    if (!data || !data.runs.length) return;
    if (legend) legend.hidden = false;
    for (const n of svg.querySelectorAll('.n[data-k]')) {
      // A composer's box holds its kinds of mod: their results are its own, a failure first
      const keys = [n.dataset.k, ...(n.dataset.has || '').split(' ').filter(Boolean)];
      const runs = data.runs.map((_, i) => {
        const got = keys.map(k => (data.marks[k] || [])[i]).filter(Boolean);
        return got.find(m => !m.ok) || got[0] || null;
      });
      const last = runs.find(Boolean);
      const r = n.querySelector('rect');
      const dot = document.createElementNS('http://www.w3.org/2000/svg', 'circle');
      dot.setAttribute('cx', +r.getAttribute('x') + +r.getAttribute('width') - 11);
      dot.setAttribute('cy', +r.getAttribute('y') + 11);
      dot.setAttribute('r', 5);
      dot.setAttribute('class', 'ci ' + (!last ? 'none' : last.ok ? 'ok' : 'bad'));
      n.append(dot);
      const name = n.querySelector('text').textContent;
      n.setAttribute('aria-label', name + ': ' + (!last ? 'no CI result yet' : last.ok ? 'passed in CI' : 'failed in CI'));
      const open = () => {
        card.replaceChildren();
        const h = document.createElement('b');
        h.textContent = name;
        const strip = document.createElement('p');
        strip.className = 'ci-runs';
        data.runs.slice().reverse().forEach((run, i) => {
          const m = runs[data.runs.length - 1 - i];
          const sq = document.createElement('i');
          sq.className = !m ? 'none' : m.ok ? 'ok' : 'bad';
          sq.title = run.sha.slice(0, 7) + ', ' + ago(run.date) + ': ' + (!m ? 'no result' : m.ok ? 'passed' : 'failed');
          strip.append(sq);
        });
        const what = document.createElement('p');
        what.textContent = !last ? 'No automated test covers this box yet.' : (last.ok ? 'Passed: ' : 'Failed: ') + last.d;
        card.append(h, strip, what);
        if (last) {
          const a = document.createElement('a');
          a.href = last.job;
          a.textContent = 'Open the CI job';
          a.rel = 'noopener';
          card.append(a);
        }
        const b = n.getBoundingClientRect(), o = box.parentElement.getBoundingClientRect();
        card.style.left = Math.max(0, Math.min(b.left - o.left, o.width - 280)) + 'px';
        card.style.top = (b.bottom - o.top + 6) + 'px';
        card.hidden = false;
      };
      n.addEventListener('click', e => { e.stopPropagation(); open(); });
      n.addEventListener('keydown', e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); open(); } });
    }
  }
  document.addEventListener('click', e => { if (!card.contains(e.target)) card.hidden = true; });
  document.addEventListener('keydown', e => { if (e.key === 'Escape') card.hidden = true; });

  for (const b of buttons) b.onclick = () => load(b.dataset.map);
  load('modules.svg');
})();
