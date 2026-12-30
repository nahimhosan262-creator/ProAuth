(() => {
  const still = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const dpr = Math.min(devicePixelRatio || 1, 2);
  const fit = c => {
    const w = c.clientWidth, h = c.clientHeight;
    if (c.width !== Math.round(w * dpr) || c.height !== Math.round(h * dpr)) {
      c.width = Math.round(w * dpr); c.height = Math.round(h * dpr);
    }
    const g = c.getContext('2d'); g.setTransform(dpr, 0, 0, dpr, 0, 0); g.clearRect(0, 0, w, h);
    return [g, w, h];
  };

  // 3D padlock built from small cubes
  const cubes = [];
  for (let x = -3; x <= 3; x++) for (let y = 0; y <= 4; y++) for (let z = -1; z <= 1; z++) {
    const hole = z !== 0 && x === 0 && (y === 1 || y === 2);
    cubes.push([x, y, z, hole ? [40, 28, 80] : [255, 190, 50]]);
  }
  for (let y = -4; y < 0; y++) for (const x of [-2, 2]) cubes.push([x, y, 0, [110, 225, 255]]);
  for (let x = -1; x <= 1; x++) cubes.push([x, -4, 0, [110, 225, 255]]);

  const faces = [
    [[0,0,-1], [[-1,-1,-1],[1,-1,-1],[1,1,-1],[-1,1,-1]]],
    [[0,0,1],  [[1,-1,1],[-1,-1,1],[-1,1,1],[1,1,1]]],
    [[-1,0,0], [[-1,-1,1],[-1,-1,-1],[-1,1,-1],[-1,1,1]]],
    [[1,0,0],  [[1,-1,-1],[1,-1,1],[1,1,1],[1,1,-1]]],
    [[0,-1,0], [[-1,-1,1],[1,-1,1],[1,-1,-1],[-1,-1,-1]]],
    [[0,1,0],  [[-1,1,-1],[1,1,-1],[1,1,1],[-1,1,1]]]
  ];

  const lock = document.getElementById('lock');
  let spin = 0, tilt = 0.32, drag = null;
  lock.addEventListener('pointerdown', e => { drag = [e.clientX, e.clientY]; lock.setPointerCapture(e.pointerId); });
  lock.addEventListener('pointermove', e => {
    if (!drag) return;
    spin += (e.clientX - drag[0]) * 0.01;
    tilt = Math.max(-0.9, Math.min(0.9, tilt + (e.clientY - drag[1]) * 0.006));
    drag = [e.clientX, e.clientY];
  });
  for (const n of ['pointerup', 'pointercancel']) lock.addEventListener(n, () => drag = null);

  function drawLock(t) {
    const [g, w, h] = fit(lock);
    const size = Math.min(w / 10, h / 11.5);
    const angle = spin + (still ? 0.5 : Math.sin(t / 1600) * 0.7);
    const cy = Math.cos(angle), sy = Math.sin(angle), cx = Math.cos(tilt), sx = Math.sin(tilt);
    const turn = (x, y, z) => {
      const x1 = x * cy - z * sy, z1 = x * sy + z * cy;
      return [x1, y * cx - z1 * sx, y * sx + z1 * cx];
    };
    const bob = still ? 0 : Math.sin(t / 700) * 6;
    const list = [];
    for (const [x, y, z, col] of cubes) {
      for (const [n, pts] of faces) {
        const rn = turn(...n);
        const p = pts.map(v => turn(x + v[0] * 0.47, y + v[1] * 0.47, z + v[2] * 0.47));
        const mid = [0, 1, 2].map(i => (p[0][i] + p[2][i]) / 2);
        const cam = 22;
        // skip faces pointing away from the camera
        if (rn[0] * mid[0] + rn[1] * mid[1] + rn[2] * (mid[2] + cam) >= 0) continue;
        const light = 0.45 + 0.55 * Math.max(0, -rn[2] * 0.75 - rn[1] * 0.55 + rn[0] * 0.35);
        const points = p.map(([px, py, pz]) => {
          const s = size * cam / (cam + pz);
          return [w / 2 + px * s, h / 2 + py * s + bob];
        });
        list.push([mid[2], points, `rgb(${col.map(c => Math.min(255, c * light) | 0)})`]);
      }
    }
    list.sort((a, b) => b[0] - a[0]);
    for (const [, p, color] of list) {
      g.beginPath(); p.forEach((q, i) => i ? g.lineTo(...q) : g.moveTo(...q)); g.closePath();
      g.fillStyle = color; g.fill(); g.strokeStyle = '#0a081866'; g.stroke();
    }
  }

  // linked particles that move away from the pointer
  const sky = document.getElementById('sky');
  const dots = Array.from({length: innerWidth < 700 ? 38 : 80}, () => ({x: Math.random(), y: Math.random(), vx: (Math.random() - 0.5) * 0.0006, vy: (Math.random() - 0.5) * 0.0006, r: 1 + Math.random() * 3}));
  let mx = -999, my = -999;
  addEventListener('pointermove', e => { mx = e.clientX; my = e.clientY; });
  function drawSky() {
    const [g, w, h] = fit(sky);
    const pos = dots.map(d => {
      if (!still) { d.x += d.vx; d.y += d.vy; }
      if (d.x < 0 || d.x > 1) d.vx *= -1;
      if (d.y < 0 || d.y > 1) d.vy *= -1;
      let x = d.x * w, y = d.y * h;
      const dist = Math.hypot(x - mx, y - my);
      if (dist < 150 && dist > 0) { x += (x - mx) / dist * (150 - dist) * 0.5; y += (y - my) / dist * (150 - dist) * 0.5; }
      return [x, y, d.r];
    });
    g.lineWidth = 1; g.fillStyle = '#e68e2e99';
    pos.forEach(([x, y, r], i) => {
      for (let j = i + 1; j < pos.length; j++) {
        const far = Math.hypot(x - pos[j][0], y - pos[j][1]);
        if (far < 140) { g.strokeStyle = `rgba(245,211,147,${(1 - far / 140) * 0.35})`; g.beginPath(); g.moveTo(x, y); g.lineTo(pos[j][0], pos[j][1]); g.stroke(); }
      }
      g.beginPath(); g.arc(x, y, r, 0, 7); g.fill();
    });
  }

  // countdown bar like the one in game
  const secs = document.getElementById('secs'), fill = document.getElementById('fill');
  function frame(t) {
    drawSky();
    if (lock.clientWidth) drawLock(t);
    const left = still ? 54 : 60 - (t / 1000) % 60;
    secs.textContent = Math.ceil(left); fill.style.width = left / 60 * 100 + '%';
    requestAnimationFrame(frame);
  }
  requestAnimationFrame(frame);

  // one screen per section, with a three-layer curtain between them
  const pages = [...document.querySelectorAll('.page')], curtain = document.getElementById('curtain');
  const show = id => {
    if (!pages.some(p => p.id === id)) id = 'home';
    pages.forEach(p => p.classList.toggle('on', p.id === id));
    document.querySelectorAll('.side a').forEach(a => a.classList.toggle('on', a.hash === '#' + id));
    scrollTo(0, 0);
  };
  document.documentElement.classList.add('js');
  show(location.hash.slice(1));
  let timer;
  addEventListener('hashchange', () => {
    const id = location.hash.slice(1);
    if (still) return show(id);
    curtain.classList.remove('run'); void curtain.offsetWidth; curtain.classList.add('run');
    clearTimeout(timer); timer = setTimeout(() => show(id), 450);
  });

  if (!still && matchMedia('(hover: hover)').matches) document.querySelectorAll('.card').forEach(card => {
    card.addEventListener('pointermove', e => {
      const r = card.getBoundingClientRect();
      const x = (e.clientX - r.left) / r.width - 0.5, y = (e.clientY - r.top) / r.height - 0.5;
      card.style.transform = `perspective(700px) rotateY(${x * 12}deg) rotateX(${-y * 12}deg) translateY(-4px)`;
    });
    card.addEventListener('pointerleave', () => card.style.transform = '');
  });
})();
