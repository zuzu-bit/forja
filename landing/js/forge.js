/* FORJA — "forge" hero: hand-written WebGL (no libraries).
   Layer 1: fbm fire glow + topographic contour lines.  Layer 2: additive ember particles (gl.POINTS). */
(function () {
  'use strict';
  var canvas = document.getElementById('forge');
  if (!canvas) return;
  var reduced = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  var gl = canvas.getContext('webgl', { alpha: true, antialias: false, premultipliedAlpha: true, powerPreference: 'low-power' });
  if (!gl) { canvas.style.background = 'radial-gradient(60% 50% at 50% 100%, rgba(242,155,60,.25), transparent 70%)'; return; }

  function sh(type, src) {
    var s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s);
    if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) { console.warn(gl.getShaderInfoLog(s)); return null; }
    return s;
  }
  function prog(vs, fs) {
    var p = gl.createProgram(); gl.attachShader(p, sh(gl.VERTEX_SHADER, vs)); gl.attachShader(p, sh(gl.FRAGMENT_SHADER, fs)); gl.linkProgram(p);
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) { console.warn(gl.getProgramInfoLog(p)); return null; }
    return p;
  }

  /* ---------- background: fire + contours ---------- */
  var bgVS = 'attribute vec2 p;varying vec2 v;void main(){v=p*.5+.5;gl_Position=vec4(p,0.,1.);}';
  var bgFS = [
    'precision mediump float;varying vec2 v;uniform float t;uniform vec2 r;uniform vec2 m;',
    'float hash(vec2 p){return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5453);}',
    'float noise(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);',
    ' return mix(mix(hash(i),hash(i+vec2(1,0)),f.x),mix(hash(i+vec2(0,1)),hash(i+vec2(1,1)),f.x),f.y);}',
    'float fbm(vec2 p){float a=.5,s=0.;for(int i=0;i<4;i++){s+=a*noise(p);p=p*2.03+vec2(1.7,9.2);a*=.5;}return s;}',
    'void main(){',
    ' vec2 uv=v; float asp=r.x/r.y; vec2 q=vec2((uv.x-.5)*asp,uv.y);',
    ' q+= (m-.5)*vec2(.04,.02);',
    // fire column rising from bottom centre
    ' float n=fbm(vec2(q.x*2.2, q.y*3.2 - t*.55));',
    ' float n2=fbm(vec2(q.x*4.5+7., q.y*5.5 - t*1.1));',
    ' float col=exp(-pow(q.x*1.9,2.)) ;',
    ' float fall=smoothstep(1.05,0.0,uv.y+ (n-.5)*.35);',
    ' float fire=col*fall*(0.55+0.9*n2);',
    ' fire=pow(max(fire,0.),1.6);',
    ' vec3 c1=vec3(.52,.20,.07), c2=vec3(.95,.55,.18), c3=vec3(1.,.82,.45);',
    ' vec3 fc=mix(c1,c2,smoothstep(.15,.6,fire)); fc=mix(fc,c3,smoothstep(.55,1.1,fire));',
    ' vec3 base=vec3(.039,.043,.035);',
    ' vec3 color=base+fc*fire*.95;',
    // topographic contours
    ' float h=fbm(vec2(q.x*1.6+3., uv.y*1.6 + t*.02));',
    ' float lines=abs(fract(h*9.)-.5); lines=1.-smoothstep(.0,.06,lines);',
    ' color+=vec3(.14,.17,.11)*lines*.55*(1.-fire);',
    // slow olive haze
    ' color+=vec3(.06,.08,.05)*fbm(vec2(q.x*1.2-t*.05, uv.y*1.2))*.8;',
    // vignette
    ' float vg=smoothstep(1.35,.35,length(vec2((uv.x-.5)*1.6,(uv.y-.5)*1.1)));',
    ' color*=mix(.55,1.,vg);',
    ' gl_FragColor=vec4(color,1.);}'
  ].join('\n');

  /* ---------- embers ---------- */
  var N = 360;
  var emVS = [
    'attribute vec4 s;uniform float t;uniform vec2 r;uniform vec2 m;uniform float dpr;varying float a;varying float l;',
    'void main(){',
    ' float life=fract(s.y+t*s.z);',
    ' float depth=.4+.6*fract(s.w*7.31);',
    ' float x=s.x+ .06*sin(t*1.1+s.y*31.)+ .03*sin(t*2.7+s.w*17.);',
    ' x+= (m.x-.5)*.16*depth;',
    ' float y=-1.15+life*2.5 + (m.y-.5)*.08*depth;',
    ' float asp=r.x/r.y; x*=1.0; ',
    ' gl_Position=vec4(x,y,0.,1.);',
    ' float fade=smoothstep(0.,.12,life)*(1.-smoothstep(.55,1.,life));',
    ' a=fade*depth; l=life;',
    ' gl_PointSize=(1.5+s.w*4.5)*dpr*(1.2-life*.7)*(.6+.6*depth)*(r.y/700.);',
    '}'
  ].join('\n');
  var emFS = [
    'precision mediump float;varying float a;varying float l;',
    'void main(){vec2 d=gl_PointCoord-.5;float q=dot(d,d);float k=smoothstep(.25,.02,q);',
    ' vec3 c=mix(vec3(1.,.85,.5),vec3(.95,.45,.15),smoothstep(.1,.7,l)); c=mix(c,vec3(.6,.15,.05),smoothstep(.7,1.,l));',
    ' gl_FragColor=vec4(c*k*a,k*a);}'
  ].join('\n');

  var pBg = prog(bgVS, bgFS), pEm = prog(emVS, emFS);
  if (!pBg || !pEm) return;

  var quad = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, quad);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
  var seeds = new Float32Array(N * 4);
  for (var i = 0; i < N; i++) {
    var g = (Math.random() - .5);
    seeds[i * 4] = g * 2.2 * (Math.abs(g) < .25 ? 1 : 1.0) + (Math.random() - .5) * .2; // x in clip space, denser at centre
    seeds[i * 4 + 1] = Math.random();                      // phase
    seeds[i * 4 + 2] = .035 + Math.random() * .07;          // speed (cycles / s)
    seeds[i * 4 + 3] = Math.random();                      // size seed
  }
  var sb = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, sb); gl.bufferData(gl.ARRAY_BUFFER, seeds, gl.STATIC_DRAW);

  var U = function (p, n) { return gl.getUniformLocation(p, n); };
  var bgU = { t: U(pBg, 't'), r: U(pBg, 'r'), m: U(pBg, 'm'), p: gl.getAttribLocation(pBg, 'p') };
  var emU = { t: U(pEm, 't'), r: U(pEm, 'r'), m: U(pEm, 'm'), dpr: U(pEm, 'dpr'), s: gl.getAttribLocation(pEm, 's') };

  var W = 0, H = 0, dpr = 1, mouse = [.5, .5], target = [.5, .5], running = false, visible = true, raf = 0, t0 = performance.now();
  function resize() {
    dpr = Math.min(window.devicePixelRatio || 1, 1.25);
    var w = canvas.clientWidth, h = canvas.clientHeight;
    if (!w || !h) return;
    W = Math.round(w * dpr); H = Math.round(h * dpr);
    if (canvas.width !== W || canvas.height !== H) { canvas.width = W; canvas.height = H; }
    gl.viewport(0, 0, W, H);
  }
  function frame() {
    raf = 0;
    resize(); if (!W) { if (running) raf = requestAnimationFrame(frame); return; }
    mouse[0] += (target[0] - mouse[0]) * .06; mouse[1] += (target[1] - mouse[1]) * .06;
    var t = (performance.now() - t0) / 1000;
    gl.disable(gl.BLEND);
    gl.useProgram(pBg); gl.bindBuffer(gl.ARRAY_BUFFER, quad);
    gl.enableVertexAttribArray(bgU.p); gl.vertexAttribPointer(bgU.p, 2, gl.FLOAT, false, 0, 0);
    gl.uniform1f(bgU.t, t); gl.uniform2f(bgU.r, W, H); gl.uniform2f(bgU.m, mouse[0], mouse[1]);
    gl.drawArrays(gl.TRIANGLES, 0, 3);
    gl.disableVertexAttribArray(bgU.p);
    gl.enable(gl.BLEND); gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
    gl.useProgram(pEm); gl.bindBuffer(gl.ARRAY_BUFFER, sb);
    gl.enableVertexAttribArray(emU.s); gl.vertexAttribPointer(emU.s, 4, gl.FLOAT, false, 0, 0);
    gl.uniform1f(emU.t, t); gl.uniform2f(emU.r, W, H); gl.uniform2f(emU.m, mouse[0], mouse[1]); gl.uniform1f(emU.dpr, dpr);
    gl.drawArrays(gl.POINTS, 0, N);
    gl.disableVertexAttribArray(emU.s);
    if (running && !reduced) raf = requestAnimationFrame(frame);
  }
  function start() { if (running) return; running = true; if (!raf) raf = requestAnimationFrame(frame); }
  function stop() { running = false; if (raf) { cancelAnimationFrame(raf); raf = 0; } }

  var hero = canvas.parentElement;
  hero.addEventListener('pointermove', function (e) {
    var b = hero.getBoundingClientRect(); target = [(e.clientX - b.left) / b.width, 1 - (e.clientY - b.top) / b.height];
  }, { passive: true });
  if ('IntersectionObserver' in window) {
    new IntersectionObserver(function (es) { visible = es[0].isIntersecting; if (visible && !document.hidden) start(); else stop(); }, { threshold: 0.02 }).observe(hero);
  } else start();
  document.addEventListener('visibilitychange', function () { if (document.hidden) stop(); else if (visible) start(); });
  window.addEventListener('resize', function () { resize(); if (reduced) frame(); }, { passive: true });
  resize(); frame();
  if (reduced) stop();
})();
