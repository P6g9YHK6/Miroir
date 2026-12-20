// The phone and the browser in the hero are misted over. Wiping one wipes the other, like the real
// thing mirrors the phone. Without JavaScript both are simply clear.
(function () {
  var fogs = [].slice.call(document.querySelectorAll('.fog'));
  var touch = document.getElementById('touch'), hint = document.getElementById('hint');
  var still = matchMedia('(prefers-reduced-motion: reduce)').matches;
  // Wiped strokes in fractions of the picture, kept to draw them again after a resize
  var strokes = [], drawing = null, demo = 0;

  function wipe(c, a, b) {
    var g = c.getContext('2d');
    g.globalCompositeOperation = 'destination-out';
    g.lineCap = 'round';
    // A soft edge around a clear middle
    [[.2, .1], [.185, .12], [.17, .15], [.155, .2], [.14, .3], [.12, 1]].forEach(function (s) {
      g.lineWidth = c.height * s[0];
      g.strokeStyle = 'rgba(0,0,0,' + s[1] + ')';
      g.beginPath(); g.moveTo(a[0] * c.width, a[1] * c.height); g.lineTo(b[0] * c.width + .01, b[1] * c.height); g.stroke();
    });
  }
  function mist(c) {
    var r = c.getBoundingClientRect(), k = Math.min(devicePixelRatio || 1, 2);
    c.width = Math.round(r.width * k); c.height = Math.round(r.height * k);
    var g = c.getContext('2d');
    g.fillStyle = 'rgba(214,230,238,.86)';
    g.fillRect(0, 0, c.width, c.height);
    strokes.forEach(function (s) { for (var i = 0; i < s.length; i++) wipe(c, s[Math.max(0, i - 1)], s[i]); });
  }
  function redraw() { fogs.forEach(mist); }
  function add(p) {
    var last = drawing[drawing.length - 1] || p;
    drawing.push(p);
    fogs.forEach(function (c) { wipe(c, last, p); });
  }

  // One wipe by itself on load, to show what happens
  function path(t) { return [.1 + .8 * t, .5 + .24 * Math.sin(t * Math.PI * 3)]; }
  function show() {
    cancelAnimationFrame(demo);
    strokes = [drawing = []];
    redraw();
    if (still) { for (var i = 0; i <= 40; i++) add(path(i / 40)); drawing = null; return; }
    var from = performance.now() + 500, done = 0;
    (function step(now) {
      var t = Math.min(1, (now - from) / 1500);
      for (; t > 0 && done <= t * 60; done++) add(path(done / 60));
      if (t < 1) demo = requestAnimationFrame(step); else drawing = null;
    })(performance.now());
  }

  function at(e) { var r = touch.getBoundingClientRect(); return [(e.clientX - r.left) / r.width, (e.clientY - r.top) / r.height]; }
  touch.addEventListener('pointerdown', function (e) {
    cancelAnimationFrame(demo);
    touch.setPointerCapture(e.pointerId);
    strokes.push(drawing = []);
    add(at(e));
  });
  touch.addEventListener('pointermove', function (e) { if (drawing && touch.hasPointerCapture(e.pointerId)) add(at(e)); });
  ['pointerup', 'pointercancel'].forEach(function (n) { touch.addEventListener(n, function () { drawing = null; }); });
  document.getElementById('again').addEventListener('click', function () {
    cancelAnimationFrame(demo); strokes = []; drawing = null; redraw();
  });
  var width = innerWidth;
  addEventListener('resize', function () { if (innerWidth !== width) { width = innerWidth; redraw(); } });

  hint.hidden = false;
  if (document.readyState === 'complete') show(); else addEventListener('load', show);
})();
