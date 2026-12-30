// MCU particle-constellation orb (pure Canvas 2D, no WebGL, no external libs).
// 3D Fibonacci-sphere points, depth shading, constellation links, orbital rings, degree dial.

const PALETTES = {
  mk7: { dot: [92, 214, 255], rim: [142, 108, 255], glow: [63, 216, 255], core: [220, 248, 255] },
  mklv: { dot: [255, 200, 96], rim: [63, 216, 255], glow: [255, 195, 77], core: [255, 246, 220] },
  crimson: { dot: [255, 92, 112], rim: [255, 185, 77], glow: [255, 59, 92], core: [255, 224, 224] },
  emerald: { dot: [72, 236, 168], rim: [63, 216, 255], glow: [46, 229, 157], core: [220, 255, 240] },
  arctic: { dot: [190, 232, 255], rim: [92, 150, 255], glow: [130, 200, 255], core: [250, 253, 255] },
  violet: { dot: [186, 132, 255], rim: [92, 214, 255], glow: [158, 108, 255], core: [242, 230, 255] },
};

export function initParticleOrb(canvas, getTheme, getState) {
  if (!canvas) return () => {};
  const ctx = canvas.getContext("2d");
  if (!ctx) return () => {};

  const N = 440;
  const pts = [];
  const golden = Math.PI * (3 - Math.sqrt(5));
  for (let i = 0; i < N; i++) {
    const y = 1 - (i / (N - 1)) * 2;
    const r = Math.sqrt(Math.max(0, 1 - y * y));
    const th = golden * i;
    const jitter = 0.86 + ((i * 37) % 100) / 100 * 0.18;
    pts.push({
      x: Math.cos(th) * r * jitter,
      y: y * jitter,
      z: Math.sin(th) * r * jitter,
      big: i % 17 === 0,
      phase: (i % 23) / 23 * Math.PI * 2,
    });
  }
  const nodes = pts.filter(p => p.big).slice(0, 26);
  const links = [];
  for (let i = 0; i < nodes.length; i++) {
    for (let j = i + 1; j < nodes.length; j++) {
      const d = Math.hypot(nodes[i].x - nodes[j].x, nodes[i].y - nodes[j].y, nodes[i].z - nodes[j].z);
      if (d < 0.72) links.push([nodes[i], nodes[j]]);
    }
  }

  let w = 0, h = 0, dpr = 1;
  let yaw = 0, pitch = 0.22;
  let raf = 0;
  let powersave = false;
  const reduce = window.matchMedia("(prefers-reduced-motion: reduce)").matches;

  function resize() {
    const rect = canvas.getBoundingClientRect();
    dpr = Math.min(2, window.devicePixelRatio || 1);
    w = Math.max(100, rect.width);
    h = Math.max(100, rect.height);
    canvas.width = Math.round(w * dpr);
    canvas.height = Math.round(h * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }

  function rgb(c, a) { return `rgba(${c[0]},${c[1]},${c[2]},${a})`; }

  function project(p, cx, cy, R, cyaw, spitch, cpitch) {
    const x1 = p.x * cyaw - p.z * Math.sin(cyaw);
    const z1 = p.x * Math.sin(cyaw) + p.z * cyaw;
    const y2 = p.y * cpitch - z1 * spitch;
    const z2 = p.y * spitch + z1 * cpitch;
    const persp = 2.9 / (2.9 - z2 * 0.9);
    return { sx: cx + x1 * R * persp, sy: cy + y2 * R * persp, z: z2, persp };
  }

  function draw(t) {
    const theme = PALETTES[getTheme()] || PALETTES.mk7;
    const state = (getState() || "idle").toLowerCase();
    const busy = state === "working" || state === "thinking" || state === "transcribing"
      || state === "listening" || state === "speaking";
    const cx = w / 2, cy = h / 2;
    const R = Math.min(w, h) * 0.34;
    const pulse = 1 + (busy ? 0.035 : 0.018) * Math.sin(t * (busy ? 3.4 : 1.6));
    ctx.clearRect(0, 0, w, h);

    // Ambient bloom
    const g = ctx.createRadialGradient(cx, cy, 0, cx, cy, R * 1.85);
    g.addColorStop(0, rgb(theme.glow, busy ? 0.17 : 0.11));
    g.addColorStop(0.5, rgb(theme.rim, 0.05));
    g.addColorStop(1, rgb(theme.glow, 0));
    ctx.fillStyle = g;
    ctx.beginPath(); ctx.arc(cx, cy, R * 1.85, 0, Math.PI * 2); ctx.fill();

    // Degree dial + thin outer circle + cardinal markers
    ctx.strokeStyle = rgb(theme.dot, 0.16);
    ctx.lineWidth = 1;
    ctx.beginPath(); ctx.arc(cx, cy, R * 1.30 * pulse, 0, Math.PI * 2); ctx.stroke();
    ctx.beginPath(); ctx.arc(cx, cy, R * 1.24 * pulse, 0, Math.PI * 2); ctx.stroke();
    ctx.font = `${Math.max(8, Math.round(R * 0.055))}px ui-monospace, monospace`;
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    for (let deg = 0; deg < 360; deg += 30) {
      const a = (deg - 90) * Math.PI / 180;
      const major = deg % 90 === 0;
      const r1 = R * 1.30 * pulse;
      const r2 = r1 + (major ? 8 : 4);
      ctx.strokeStyle = rgb(major ? theme.core : theme.dot, major ? 0.42 : 0.18);
      ctx.beginPath();
      ctx.moveTo(cx + Math.cos(a) * r1, cy + Math.sin(a) * r1);
      ctx.lineTo(cx + Math.cos(a) * r2, cy + Math.sin(a) * r2);
      ctx.stroke();
      if (major) {
        ctx.fillStyle = rgb(theme.dot, 0.36);
        ctx.fillText(String(deg).padStart(3, "0"), cx + Math.cos(a) * (r2 + 12), cy + Math.sin(a) * (r2 + 12));
      }
    }
    // Cardinal triangle ticks
    ctx.fillStyle = rgb(theme.core, 0.65);
    for (const a of [-Math.PI / 2, 0, Math.PI / 2, Math.PI]) {
      const tx = cx + Math.cos(a) * R * 1.42;
      const ty = cy + Math.sin(a) * R * 1.42;
      ctx.beginPath();
      ctx.moveTo(tx, ty);
      ctx.lineTo(tx + Math.cos(a + 2.5) * 5, ty + Math.sin(a + 2.5) * 5);
      ctx.lineTo(tx + Math.cos(a - 2.5) * 5, ty + Math.sin(a - 2.5) * 5);
      ctx.closePath(); ctx.fill();
    }

    // Orbital rings (tilted ellipses, Iron Man / AYATO vibe)
    const cyaw = Math.cos(yaw), syaw = Math.sin(yaw);
    const cpitch = Math.cos(pitch), spitch = Math.sin(pitch);
    for (let k = 0; k < 2; k++) {
      ctx.save();
      ctx.translate(cx, cy);
      ctx.rotate(0.32 + k * 0.68 + Math.sin(t * 0.12 + k) * 0.06);
      ctx.strokeStyle = rgb(k === 0 ? theme.glow : theme.rim, 0.24);
      ctx.lineWidth = 1.2;
      ctx.beginPath();
      ctx.ellipse(0, 0, R * (1.42 + k * 0.10), R * (0.38 + k * 0.12), 0, 0, Math.PI * 2);
      ctx.stroke();
      ctx.restore();
    }

    // Project all points
    const proj = pts.map(p => ({ ...project(p, cx, cy, R * pulse, cyaw, spitch, cpitch), p }));

    // Constellation links (back-to-front, subtle)
    ctx.lineWidth = 0.7;
    for (const [a, b] of links) {
      const pa = project(a, cx, cy, R * pulse, cyaw, spitch, cpitch);
      const pb = project(b, cx, cy, R * pulse, cyaw, spitch, cpitch);
      const depth = (pa.z + pb.z + 2) / 4;
      ctx.strokeStyle = rgb(theme.dot, 0.05 + Math.max(0, depth) * 0.14);
      ctx.beginPath(); ctx.moveTo(pa.sx, pa.sy); ctx.lineTo(pb.sx, pb.sy); ctx.stroke();
    }

    // Particle field
    for (const q of proj) {
      const depth = (q.z + 1.05) / 2.1; // 0 back .. 1 front
      const alpha = 0.14 + Math.max(0, Math.min(1, depth)) * (busy ? 0.82 : 0.68);
      const shimmer = 0.72 + 0.28 * Math.sin(t * 2.2 + q.p.phase);
      const rad = (q.p.big ? 2.3 : 1.05) * q.persp * (0.75 + depth * 0.5);
      const col = q.z > 0.45 ? theme.core : (q.z < -0.35 ? theme.rim : theme.dot);
      ctx.fillStyle = rgb(col, alpha * shimmer);
      ctx.beginPath(); ctx.arc(q.sx, q.sy, rad, 0, Math.PI * 2); ctx.fill();
      if (q.p.big && q.z > 0.1) {
        ctx.fillStyle = rgb(theme.glow, alpha * 0.22);
        ctx.beginPath(); ctx.arc(q.sx, q.sy, rad * 3.2, 0, Math.PI * 2); ctx.fill();
      }
    }

    // Core flare
    const cr = R * (0.14 + 0.03 * Math.sin(t * 2.6));
    const cg = ctx.createRadialGradient(cx, cy, 0, cx, cy, cr * 2.2);
    cg.addColorStop(0, rgb(theme.core, busy ? 0.52 : 0.34));
    cg.addColorStop(0.4, rgb(theme.glow, busy ? 0.22 : 0.12));
    cg.addColorStop(1, rgb(theme.glow, 0));
    ctx.fillStyle = cg;
    ctx.beginPath(); ctx.arc(cx, cy, cr * 2.2, 0, Math.PI * 2); ctx.fill();
  }

  resize();
  const ro = typeof ResizeObserver !== "undefined" ? new ResizeObserver(resize) : null;
  if (ro) ro.observe(canvas);
  else window.addEventListener("resize", resize);

  let last = 0;
  function frame(ms) {
    if (document.hidden) { raf = requestAnimationFrame(frame); return; }
    const interval = powersave ? 90 : 0;
    if (interval && ms - last < interval) { raf = requestAnimationFrame(frame); return; }
    const dt = Math.min(0.06, (ms - last) / 1000 || 0.016);
    last = ms;
    if (!reduce && !powersave) {
      const state = (getState() || "idle").toLowerCase();
      const speed = state === "working" || state === "thinking" ? 0.55 : 0.28;
      yaw += dt * speed;
      pitch = 0.22 + Math.sin(ms / 5200) * 0.10;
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
