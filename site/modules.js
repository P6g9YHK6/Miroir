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
    } catch (e) { /* the picture stays as it is */ }
    for (const b of buttons) b.setAttribute('aria-pressed', String(b.dataset.map === src));
  }

  for (const b of buttons) b.onclick = () => load(b.dataset.map);
  load('modules.svg');
})();
