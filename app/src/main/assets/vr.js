/* Headset view: the stream once for each eye, side by side, bent to undo a phone headset's lenses.
 * Loaded by the viewer page the first time it's turned on, and uses the page's own helpers:
 * $, t, store, app and mediaEl. Tap the picture for its settings; Escape, Back or Leave ends it. */
(function () {
  "use strict";
  // Lens distortion for common viewers (k1, k2, as Google's Cardboard viewer profiles give them),
  // and none for video glasses that show each half of the screen to one eye as it is
  var LENSES = [["Cardboard v1", .441, .156], ["Cardboard v2", .34, .55], [t("vr_flat"), 0, 0]];
  var saved = {};
  try { saved = JSON.parse(store("miroir.vr") || "{}") || {}; } catch (e) { /* none yet */ }
  var lens = saved.lens >= 0 && saved.lens < LENSES.length ? saved.lens : 1;
  var size = saved.size || 1, eyes = saved.eyes || 0;
  var on = false, frame = 0, wake = null, gl, flat, prog, tex, canvas, bar, u = {};

  var VS = "attribute vec2 p;varying vec2 v;void main(){v=vec2(p.x*.5+.5,.5-p.y*.5);gl_Position=vec4(p,0.,1.);}";
  // Each half of the screen is an eye. A point there is pushed outwards by the lens formula, then
  // looked up in the picture, fitted to the eye and scaled by the size setting.
  var FS = "precision mediump float;varying vec2 v;uniform sampler2D t;uniform vec2 k;uniform float a,s,z,e;" +
    "void main(){float r=step(.5,v.x);vec2 q=vec2((fract(v.x*2.)-.5+(1.-2.*r)*e)*2.*a,(v.y-.5)*2.);" +
    "float d=dot(q,q)*.25;q*=1.+k.x*d+k.y*d*d;vec2 h=(s>a?vec2(a,a/s):vec2(s,1.))*z;q=q/h*.5+.5;" +
    "gl_FragColor=any(lessThan(q,vec2(0.)))||any(greaterThan(q,vec2(1.)))?vec4(0.,0.,0.,1.):texture2D(t,q);}";

  function save() { store("miroir.vr", JSON.stringify({lens: lens, size: size, eyes: eyes})); }

  function setUp() {
    canvas = document.createElement("canvas");
    canvas.id = "vr";
    canvas.setAttribute("role", "img");
    // preserveDrawingBuffer: the page test reads the picture back
    gl = canvas.getContext("webgl", {alpha: false, antialias: false, preserveDrawingBuffer: true});
    // Some browsers turn WebGL off (IronFox and others, against fingerprinting): the eyes are then drawn
    // side by side as they are, without bending them for the lenses
    if (gl) glSetUp(); else flat = canvas.getContext("2d");
    if (!gl && !flat) { canvas = null; return false; }
    var css = document.createElement("style");
    css.textContent = "#vr{position:fixed;inset:0;width:100%;height:100%;z-index:50;background:#000;cursor:none}" +
      "#vr-bar{position:fixed;left:50%;bottom:16px;transform:translateX(-50%);z-index:51;display:flex;gap:6px;align-items:center;padding:8px;border-radius:14px}" +
      "#vr-bar[hidden]{display:none}#vr-bar button{min-width:44px;min-height:44px;padding:0 12px;border-radius:10px}" +
      "#vr-bar span{padding:0 4px;color:var(--muted,#aab)}";
    document.head.appendChild(css);
    bar = document.createElement("div");
    bar.id = "vr-bar";
    bar.className = "glass";
    bar.setAttribute("role", "toolbar");
    bar.setAttribute("aria-label", t("vr"));
    bar.hidden = true;
    function button(text, name, act) {
      var b = document.createElement("button");
      b.className = "btn";
      b.textContent = text;
      if (name) b.setAttribute("aria-label", name);
      b.onclick = function (ev) { ev.stopPropagation(); act(b); save(); };
      bar.appendChild(b);
      return b;
    }
    function label(text) { var s = document.createElement("span"); s.textContent = text; bar.appendChild(s); }
    // Named with what it shows, as speech input users say what they see
    function lensName(b) { b.textContent = LENSES[lens][0]; b.setAttribute("aria-label", t("vr_lens") + ": " + LENSES[lens][0]); }
    var pick = button("", "", function (b) { lens = (lens + 1) % LENSES.length; lensName(b); });
    lensName(pick);
    pick.hidden = !!flat;
    button("\u2212", t("vr_size") + " \u2212", function () { size = Math.max(.5, size - .05); });
    label(t("vr_size"));
    button("+", t("vr_size") + " +", function () { size = Math.min(1.6, size + .05); });
    button("\u2212", t("vr_eyes") + " \u2212", function () { eyes = Math.max(-.15, eyes - .01); });
    label(t("vr_eyes"));
    button("+", t("vr_eyes") + " +", function () { eyes = Math.min(.15, eyes + .01); });
    button(t("vr_exit"), "", function () { stop(); });
    canvas.onclick = function () { bar.hidden = !bar.hidden; if (!bar.hidden) bar.querySelector("button").focus(); };
    return true;
  }

  function glSetUp() {
    function shader(type, src) { var s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s); return s; }
    prog = gl.createProgram();
    gl.attachShader(prog, shader(gl.VERTEX_SHADER, VS));
    gl.attachShader(prog, shader(gl.FRAGMENT_SHADER, FS));
    gl.linkProgram(prog);
    gl.useProgram(prog);
    gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
    gl.enableVertexAttribArray(0);
    gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
    "kasze".split("").forEach(function (n) { u[n] = gl.getUniformLocation(prog, n); });
    tex = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, tex);
    // Any picture size, so no repeating and no mipmaps
    [[gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE], [gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE],
     [gl.TEXTURE_MIN_FILTER, gl.LINEAR], [gl.TEXTURE_MAG_FILTER, gl.LINEAR]]
      .forEach(function (p) { gl.texParameteri(gl.TEXTURE_2D, p[0], p[1]); });
  }

  function draw() {
    if (!on) return;
    frame = requestAnimationFrame(draw);
    var r = window.devicePixelRatio || 1, w = Math.round(canvas.clientWidth * r), h = Math.round(canvas.clientHeight * r);
    if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
    var el = mediaEl(), sw = el.naturalWidth || el.videoWidth || el.width, sh = el.naturalHeight || el.videoHeight || el.height;
    if (!sw || !sh || !w || !h || (el.readyState !== undefined && el.readyState < 2)) return;
    if (flat) {
      // The same fit and shift as the lens version, without the bending
      var a = w / 2 / h, ph = (sw / sh > a ? w / 2 / (sw / sh) : h) * size, pw = ph * sw / sh;
      flat.fillStyle = "#000";
      flat.fillRect(0, 0, w, h);
      for (var i = 0; i < 2; i++) {
        flat.save();
        flat.beginPath();
        flat.rect(i * w / 2, 0, w / 2, h);
        flat.clip();
        try { flat.drawImage(el, i * w / 2 + (.5 - (1 - 2 * i) * eyes) * w / 2 - pw / 2, (h - ph) / 2, pw, ph); } catch (e) { /* a frame still loading */ }
        flat.restore();
      }
      return;
    }
    try { gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, el); } catch (e) { return; } // a frame still loading
    gl.viewport(0, 0, w, h);
    gl.uniform2f(u.k, LENSES[lens][1], LENSES[lens][2]);
    gl.uniform1f(u.a, w / 2 / h);
    gl.uniform1f(u.s, sw / sh);
    gl.uniform1f(u.z, size);
    gl.uniform1f(u.e, eyes);
    gl.drawArrays(gl.TRIANGLES, 0, 3);
  }

  function fullscreen() { return document.fullscreenElement || document.webkitFullscreenElement; }
  function start() {
    if (on) return;
    if (!canvas && !setUp()) { toast(t("vr_none"), "warn"); return; }
    on = true;
    app.appendChild(canvas);
    app.appendChild(bar);
    bar.hidden = true;
    canvas.setAttribute("aria-label", t("vr") + ". " + t("vr_tip"));
    var req = app.requestFullscreen || app.webkitRequestFullscreen;
    var p = !fullscreen() && req && req.call(app);
    // A headset holds the phone sideways; a browser that can't keep it that way is turned by hand
    Promise.resolve(p).then(function () { if (screen.orientation && screen.orientation.lock) return screen.orientation.lock("landscape"); })
      .catch(function () { /* the browser decides */ });
    if (navigator.wakeLock) navigator.wakeLock.request("screen").then(function (l) { if (on) wake = l; else l.release(); }, function () {});
    toast(t(flat ? "vr_none" : "vr_tip"), flat ? "warn" : undefined);
    draw();
  }
  function stop() {
    if (!on) return;
    on = false;
    cancelAnimationFrame(frame);
    canvas.remove();
    bar.remove();
    if (wake) { wake.release(); wake = null; }
    try { screen.orientation.unlock(); } catch (e) { /* never locked */ }
    if (fullscreen()) (document.exitFullscreen || document.webkitExitFullscreen).call(document);
    $("btn-vr").focus();
  }
  // Back on a phone, or Escape, leaves full screen: and the headset view with it
  function left() { if (on && !fullscreen() && (app.requestFullscreen || app.webkitRequestFullscreen)) stop(); }
  document.addEventListener("fullscreenchange", left);
  document.addEventListener("webkitfullscreenchange", left);
  document.addEventListener("keydown", function (ev) { if (on && ev.key === "Escape") { ev.stopPropagation(); stop(); } }, true);

  window.VR = function () { if (on) stop(); else start(); };
  window.VR.on = function () { return on; };
})();
