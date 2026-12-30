// MCU plasma-constellation orb (pure Canvas 2D, no WebGL, no external libs).
// Dense 900-point Fibonacci sphere, animated energy filaments, orbital beads,
// floating shards, degree dial, expanding state ripples, and core flare.

const PALETTES = {
  mk7: { dot: [92, 214, 255], rim: [142, 108, 255], glow: [63, 216, 255], core: [230, 250, 255] },
  mklv: { dot: [255, 200, 96], rim: [63, 216, 255], glow: [255, 195, 77], core: [255, 246, 220] },
  crimson: { dot: [255, 92, 112], rim: [255, 185, 77], glow: [255, 59, 92], core: [255, 224, 224] },
  emerald: { dot: [72, 236, 168], rim: [63, 216, 255], glow: [46, 229, 157], core: [220, 255, 240] },
  arctic: { dot: [190, 232, 255], rim: [92, 150, 255], glow: [130, 200, 255], core: [250, 253, 255] },
  violet: { dot: [186, 132, 255], rim: [92, 214, 255], glow: [158, 108, 255], core: [242, 230, 255] },
};

export function initParticleOrb(canvas, getTheme, getState) {
  if (!canvas) return { setPaused() {}, destroy() {} };
  const ctx = canvas.getContext("2d");
  if (!ctx) return { setPaused() {}, destroy() {} };

  const N = 900;
  const pts = [];
  const golden = Math.PI * (3 - Math.sqrt(5));
  for (let i = 0; i < N; i++) {
    const y = 1 - (i / (N - 1)) * 2;
    const r = Math.sqrt(Math.max(0, 1 - y * y));
    const th = golden * i;
    const jitter = 0.84 + ((i * 37) % 100) / 100 * 0.20;
    pts.push({
      x: Math.cos(th) * r * jitter, y: y * jitter, z: Math.sin(th) * r * jitter,
      big: i % 29 === 0, phase: (i % 31) / 31 * Math.PI * 2,
    });
  }
  const nodes = [];
  for (let i = 0; i < N; i += 29) nodes.push(pts[i]);
  const links = [];
  for (let i = 0; i < nodes.length; i++) {
    let best = -1, bestD = 0.62;
    for (let j = i + 1; j < nodes.length; j++) {
      const d = Math.hypot(nodes[i].x - nodes[j].x, nodes[i].y - nodes[j].y, nodes[i].z - nodes[j].z);
      if (d > 0.22 && d < bestD) { bestD = d; best = j; }
    }
    if (best >= 0) links.push([nodes[i], nodes[best]]);
  }
  const shards = Array.from({ length: 12 }, (_, i) => ({
    a: i / 12 * Math.PI * 2, r: 1.32 + (i % 3) * 0.14, tilt: 0.4 + (i % 4) * 0.3, size: 4 + (i % 3) * 3,
  }));

  let w = 0, h = 0, dpr = 1, yaw = 0, pitch = 0.22, raf = 0;
  let powersave = false, prevState = "", ripples = [];
  const reduce = window.matchMedia("(prefers-reduced-motion: reduce)").matches;

  function resize() {
    const rect = canvas.getBoundingClientRect();
    dpr = Math.min(2, window.devicePixelRatio || 1);
    w = Math.max(100, rect.width); h = Math.max(100, rect.height);
    canvas.width = Math.round(w * dpr); canvas.height = Math.round(h * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }
  function rgb(c, a) { return `rgba(${c[0]},${c[1]},${c[2]},${a})`; }
  function project(p, cx, cy, R, cyaw, syaw, cp, sp) {
    const x1 = p.x * cyaw - p.z * syaw;
    const z1 = p.x * syaw + p.z * cyaw;
    const y2 = p.y * cp - z1 * sp;
    const z2 = p.y * sp + z1 * cp;
    const persp = 2.9 / (2.9 - z2 * 0.9);
    return { sx: cx + x1 * R * persp, sy: cy + y2 * R * persp, z: z2, persp };
  }

  function draw(t) {
    const th = PALETTES[getTheme()] || PALETTES.mk7;
    const state = (getState() || "idle").toLowerCase();
    const busy = state === "working" || state === "thinking" || state === "transcribing"
      || state === "listening" || state === "speaking";
    if (state !== prevState) {
      if (prevState) ripples.push({ t, color: busy ? th.glow : th.rim });
      prevState = state;
    }
    const cx = w / 2, cy = h / 2, R = Math.min(w, h) * 0.31;
    const pulse = 1 + (busy ? 0.035 : 0.015) * Math.sin(t * (busy ? 3.4 : 1.5));

    ctx.clearRect(0, 0, w, h);
    const g = ctx.createRadialGradient(cx, cy, 0, cx, cy, R * 2.35);
    g.addColorStop(0, rgb(th.glow, busy ? 0.20 : 0.13));
    g.addColorStop(0.45, rgb(th.rim, 0.07));
    g.addColorStop(1, rgb(th.glow, 0));
    ctx.fillStyle = g; ctx.beginPath(); ctx.arc(cx, cy, R * 2.35, 0, Math.PI * 2); ctx.fill();

    // Expanding state-change ripples
    ripples = ripples.filter(rp => t - rp.t < 1.4);
    for (const rp of ripples) {
      const k = (t - rp.t) / 1.4;
      ctx.strokeStyle = rgb(rp.color, (1 - k) * 0.45);
      ctx.lineWidth = 1.5;
      ctx.beginPath(); ctx.arc(cx, cy, R * (1.05 + k * 1.15), 0, Math.PI * 2); ctx.stroke();
    }

    // Degree dial + rotating tick ring
    ctx.strokeStyle = rgb(th.dot, 0.18); ctx.lineWidth = 1;
    ctx.beginPath(); ctx.arc(cx, cy, R * 1.36 * pulse, 0, Math.PI * 2); ctx.stroke();
    ctx.beginPath(); ctx.arc(cx, cy, R * 1.29 * pulse, 0, Math.PI * 2); ctx.stroke();
    ctx.font = `${Math.max(8, Math.round(R * 0.055))}px ui-monospace, monospace`;
    ctx.textAlign = "center"; ctx.textBaseline = "middle";
    const dialSpin = powersave ? 0 : t * 0.035;
    for (let deg = 0; deg < 360; deg += 15) {
      const a = (deg - 90) * Math.PI / 180 + dialSpin;
      const major = deg % 90 === 0;
      const r1 = R * 1.36 * pulse, r2 = r1 + (major ? 9 : 4);
      ctx.strokeStyle = rgb(major ? th.core : th.dot, major ? 0.5 : 0.18);
      ctx.beginPath(); ctx.moveTo(cx + Math.cos(a) * r1, cy + Math.sin(a) * r1);
      ctx.lineTo(cx + Math.cos(a) * r2, cy + Math.sin(a) * r2); ctx.stroke();
      if (major) {
        ctx.fillStyle = rgb(th.dot, 0.4);
        ctx.fillText(String(deg).padStart(3, "0"), cx + Math.cos(a) * (r2 + 13), cy + Math.sin(a) * (r2 + 13));
      }
    }

    // Glowing orbital rings + orbiting light beads (AYATO-style)
    const cyaw = Math.cos(yaw), syaw = Math.sin(yaw);
    const cp = Math.cos(pitch), sp = Math.sin(pitch);
    for (let k = 0; k < 2; k++) {
      ctx.save(); ctx.translate(cx, cy);
      ctx.rotate(0.35 + k * 0.72 + (powersave ? 0 : Math.sin(t * 0.3 + k) * 0.07));
      const rx = R * (1.44 + k * 0.12), ry = R * (0.36 + k * 0.10);
      ctx.strokeStyle = rgb(k === 0 ? th.glow : th.rim, busy ? 0.48 : 0.30);
      ctx.lineWidth = 1.6;
      ctx.beginPath(); ctx.ellipse(0, 0, rx, ry, 0, 0, Math.PI * 2); ctx.stroke();
      if (!powersave) {
        const ba = t * (0.9 + k * 0.4) + k * 2;
        const bx = Math.cos(ba) * rx, by = Math.sin(ba) * ry;
        const bg = ctx.createRadialGradient(bx, by, 0, bx, by, 10);
        bg.addColorStop(0, rgb(th.core, 0.95)); bg.addColorStop(1, rgb(th.glow, 0));
        ctx.fillStyle = bg; ctx.beginPath(); ctx.arc(bx, by, 10, 0, Math.PI * 2); ctx.fill();
      }
      ctx.restore();
    }

    // Floating polygon shards around the sphere
    if (!powersave) {
      for (const s of shards) {
        const a = s.a + t * 0.16;
        const sx = cx + Math.cos(a) * R * s.r;
        const sy = cy + Math.sin(a) * R * s.r * 0.72;
        ctx.save(); ctx.translate(sx, sy); ctx.rotate(a + s.tilt);
        ctx.strokeStyle = rgb(th.rim, 0.45); ctx.lineWidth = 1;
        ctx.beginPath();
        for (let p = 0; p < 3; p++) {
          const pa = p * Math.PI * 2 / 3;
          const px = Math.cos(pa) * s.size, py = Math.sin(pa) * s.size;
          if (p === 0) ctx.moveTo(px, py); else ctx.lineTo(px, py);
        }
        ctx.closePath(); ctx.stroke(); ctx.restore();
      }
    }

    const proj = pts.map(p => ({ ...project(p, cx, cy, R * pulse, cyaw, syaw, cp, sp), p }));

    // Animated energy filaments (jittered plasma arcs between surface nodes)
    if (!powersave) {
      for (let i = 0; i < links.length; i++) {
        const [a, b] = links[i];
        const pa = project(a, cx, cy, R * pulse, cyaw, syaw, cp, sp);
        const pb = project(b, cx, cy, R * pulse, cyaw, syaw, cp, sp);
        const depth = (pa.z + pb.z + 2) / 4;
        const jitter = Math.sin(t * 6 + i * 1.7) * (busy ? 5 : 2);
        const mx = (pa.sx + pb.sx) / 2 + jitter, my = (pa.sy + pb.sy) / 2 - jitter;
        ctx.strokeStyle = rgb(busy ? th.core : th.glow, 0.06 + Math.max(0, depth) * (busy ? 0.28 : 0.14));
        ctx.lineWidth = busy ? 1.1 : 0.7;
        ctx.beginPath(); ctx.moveTo(pa.sx, pa.sy); ctx.quadraticCurveTo(mx, my, pb.sx, pb.sy); ctx.stroke();
      }
    }

    // Dense particle field
    for (const q of proj) {
      const depth = (q.z + 1.05) / 2.1;
      const alpha = 0.14 + Math.max(0, Math.min(1, depth)) * (busy ? 0.85 : 0.70);
      const shimmer = powersave ? 1 : 0.70 + 0.30 * Math.sin(t * 2.4 + q.p.phase);
      const rad = (q.p.big ? 2.2 : 1.15) * q.persp * (0.75 + depth * 0.55);
      const col = q.z > 0.45 ? th.core : (q.z < -0.35 ? th.rim : th.dot);
      ctx.fillStyle = rgb(col, alpha * shimmer);
      ctx.beginPath(); ctx.arc(q.sx, q.sy, rad, 0, Math.PI * 2); ctx.fill();
      if (q.p.big && q.z > 0.15 && !powersave) {
        ctx.fillStyle = rgb(th.glow, alpha * 0.20);
        ctx.beginPath(); ctx.arc(q.sx, q.sy, rad * 3.4, 0, Math.PI * 2); ctx.fill();
      }
    }

    // Core flare + concentric pulse rings
    const cr = R * (0.17 + 0.04 * Math.sin(t * 2.8));
    const cg = ctx.createRadialGradient(cx, cy, 0, cx, cy, cr * 2.5);
    cg.addColorStop(0, rgb(th.core, busy ? 0.65 : 0.42));
    cg.addColorStop(0.35, rgb(th.glow, busy ? 0.28 : 0.16));
    cg.addColorStop(1, rgb(th.glow, 0));
    ctx.fillStyle = cg; ctx.beginPath(); ctx.arc(cx, cy, cr * 2.5, 0, Math.PI * 2); ctx.fill();
    if (!powersave) {
      for (let k = 0; k < 2; k++) {
        const phase = (t * 0.5 + k * 0.5) % 1;
        ctx.strokeStyle = rgb(th.glow, (1 - phase) * 0.30);
        ctx.lineWidth = 1;
        ctx.beginPath(); ctx.arc(cx, cy, R * (0.28 + phase * 0.95), 0, Math.PI * 2); ctx.stroke();
      }
    }
  }

  resize();
  const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(resize) : null;
  if (ro) ro.observe(canvas); else window.addEventListener("resize", resize);

  let last = 0;
  function frame(ms) {
    if (document.hidden) { raf = requestAnimationFrame(frame); return; }
    const interval = powersave ? 90 : 0;
    if (interval && ms - last < interval) { raf = requestAnimationFrame(frame); return; }
    const dt = Math.min(0.06, (ms - last) / 1000 || 0.016);
    last = ms;
    if (!reduce && !powersave) {
      const st = (getState() || "idle").toLowerCase();
      const speed = st === "working" || st === "thinking" ? 0.62 : 0.30;
      yaw += dt * speed;
      pitch = 0.22 + Math.sin(ms / 4800) * 0.12;
    }
    draw(ms / 1000);
    raf = reduce ? 0 : requestAnimationFrame(frame);
  }
  raf = requestAnimationFrame(frame);
  return {
    setPaused(p) { powersave = !!p; if (powersave) draw(performance.now() / 1000); },
    destroy() { cancelAnimationFrame(raf); if (ro) ro.disconnect(); },
  };
}
