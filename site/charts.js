// The performance page's curves: a line follows the pointer, or the arrow keys, to the nearest run
// and a readout lists every series there. The same numbers are in the table under each chart.
document.querySelectorAll('.frame[data-chart]').forEach(function (frame) {
  var d = JSON.parse(frame.getAttribute('data-chart')), svg = frame.querySelector('svg'),
    cross = svg.querySelector('.cross'), tip = frame.querySelector('.tip'), at = -1, n = d.x.length;
  function x(i) { return d.left + (n < 2 ? (d.width - d.left - d.right) / 2 : i * (d.width - d.left - d.right) / (n - 1)); }
  function show(i) {
    at = Math.max(0, Math.min(n - 1, i));
    cross.setAttribute('x1', x(at)); cross.setAttribute('x2', x(at)); cross.setAttribute('visibility', 'visible');
    tip.textContent = '';
    var head = document.createElement('b'); head.textContent = d.x[at]; tip.appendChild(head);
    d.series.forEach(function (s) {
      var row = document.createElement('span'), key = document.createElement('i'), v = s.v[at];
      key.style.background = s.color;
      row.appendChild(key);
      var num = document.createElement('strong');
      num.textContent = v == null ? 'none' : (+v.toFixed(Math.abs(v) >= 100 ? 0 : 2)).toLocaleString('en-US') + ' ' + d.unit;
      row.appendChild(num);
      row.appendChild(document.createTextNode(' ' + s.name));
      tip.appendChild(row);
    });
    tip.hidden = false;
    var left = x(at) / d.width * frame.clientWidth;
    tip.style.left = Math.min(Math.max(0, left - tip.offsetWidth / 2), frame.clientWidth - tip.offsetWidth) + 'px';
  }
  function hide() { cross.setAttribute('visibility', 'hidden'); tip.hidden = true; }
  frame.addEventListener('pointermove', function (e) {
    var r = svg.getBoundingClientRect(), px = (e.clientX - r.left) / r.width * d.width;
    show(Math.round((px - d.left) / ((d.width - d.left - d.right) / Math.max(1, n - 1))));
  });
  frame.addEventListener('pointerleave', hide);
  frame.addEventListener('focus', function () { show(at < 0 ? n - 1 : at); });
  frame.addEventListener('blur', hide);
  frame.addEventListener('keydown', function (e) {
    if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') { e.preventDefault(); show(at + (e.key === 'ArrowLeft' ? -1 : 1)); }
    else if (e.key === 'Home' || e.key === 'End') { e.preventDefault(); show(e.key === 'Home' ? 0 : n - 1); }
  });
});
