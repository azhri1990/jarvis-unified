import { mountOrb } from "/ui/vendor/orb-core.js";
import { initParticleOrb } from "/ui/hud-particles.js";

const $ = (sel) => document.querySelector(sel);
const $$ = (sel) => Array.from(document.querySelectorAll(sel));

const VIEW_ROUTES = {
  "/": "hud",
  "/index.html": "hud",
  "/chat.html": "chat",
  "/voice.html": "voice",
  "/voiceturn.html": "voice",
  "/wake-watch.html": "voice",
  "/wakewatch.html": "voice",
  "/docs.html": "docs",
  "/fs.html": "fs",
  "/selfhealstatus.html": "selfheal",
  "/selfhealerrors.html": "selfheal",
  "/selfheallast.html": "selfheal",
  "/selfcheck.html": "selfheal",
  "/selfupdatecheck.html": "selfheal",
};

let currentView = "hud";
let currentOrbState = null;
let currentOrbVariant = null;
let orbHandle = null;
let currentAgent = "jarvis";
let activeReplying = false;
let serviceTimer = null;

function esc(s) {
const plain = (v) => String(v == null ? "" : v);
  return String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

function fmtBytes(n) {
  n = Number(n || 0);
  if (n < 1024) return `${n} B`;
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
  return `${(n / 1024 / 1024).toFixed(2)} MB`;
}

function fmtTime(ts) {
  if (!ts) return "never";
  const d = new Date(Number(ts) * 1000);
  return isNaN(d.getTime()) ? "never" : d.toLocaleTimeString();
}

function updateClock() {
  const el = $("#clock");
  if (el) el.textContent = new Date().toTimeString().slice(0, 8);
}

function setView(view) {
  currentView = view;
  $$(".view").forEach((el) => {
    el.hidden = el.id !== `view-${view}`;
  });
  $$("#tabs a").forEach((a) => a.classList.toggle("active", a.dataset.view === view));
  if (view === "docs") loadDoc(new URLSearchParams(location.search).get("name") || "README");
  if (view === "fs") loadFs();
  if (view === "selfheal") loadSelfHeal();
  if (view === "chat") loadChatHistory();
  if (view === "hud" || view === "voice") refreshStatus();
}

function navigate(view, path) {
  history.pushState({ view }, "", path);
  setView(view);
}

window.addEventListener("popstate", () => {
  const view = VIEW_ROUTES[location.pathname] || "hud";
  setView(view);
});

$$("#tabs a").forEach((a) => {
  a.addEventListener("click", (e) => {
    e.preventDefault();
    navigate(a.dataset.view, a.getAttribute("href"));
  });
});

$$("[data-go]").forEach((el) => {
  el.addEventListener("click", () => {
    currentAgent = el.dataset.agent || "jarvis";
    setAgent(currentAgent);
    navigate("chat", "/chat.html");
  });
});

$$(".agent-toggle").forEach((btn) => {
  btn.addEventListener("click", () => {
    currentAgent = btn.dataset.agent || "jarvis";
    setAgent(currentAgent);
  });
});

function setAgent(register) {
  // One unified core: "tactical" selects the defensive-security register.
  currentAgent = "jarvis";
  if (register === "tactical") mcuChatMode = "tactical";
  else if (mcuChatMode === "tactical") mcuChatMode = "chat";
  $$(".agent-toggle").forEach((b) => b.classList.toggle("active", b.dataset.agent === (mcuChatMode === "tactical" ? "tactical" : "jarvis")));
  $$("#mcu-mode-chips [data-mode]").forEach((b) => b.classList.toggle("active", b.dataset.mode === mcuChatMode));
  const pill = $("#chat-agent-pill");
  if (pill) pill.textContent = mcuChatMode === "tactical" ? "UNIFIED // TACTICAL" : "J.A.R.V.I.S. UNIFIED CORE";
  const input = $("#chat-input");
  if (input) input.placeholder = "Message J.A.R.V.I.S. UNIFIED CORE…";
}

let mcuState = "idle";
let mcuChatMode = "chat";

function mountThinkingOrb(orbState, variant, detail) {
  mcuState = orbState || "idle";
  const svg = $("#main-orb");
  if (!svg) return;
  const state = ["idle", "working", "reasoning", "searching", "background", "using", "retrying", "compacting", "waiting"].includes(orbState)
    ? orbState : "idle";
  const v = variant || "default";
  if (currentOrbState === state && currentOrbVariant === v) return;
  currentOrbState = state;
  currentOrbVariant = v;
  try {
    if (orbHandle && orbHandle.destroy) orbHandle.destroy();
    svg.innerHTML = "";
    orbHandle = mountOrb(svg, {
      state,
      variant: v,
      size: 150,
      speed: 1,
      label: state,
    });
  } catch (err) {
    console.warn("orb mount failed", err);
  }
  const label = $("#orb-state");
  const sub = $("#orb-detail");
  if (label) {
    label.textContent = ["working", "thinking", "transcribing"].includes(state)
      ? "THINKING…" : state === "speaking" ? "SPEAKING"
      : state === "listening" ? "LISTENING" : state.toUpperCase();
  }
  if (sub && ["working", "thinking", "transcribing"].includes(state)) {
    sub.textContent = "Processing request…";
  }
}

function renderOrb(orb) {
  if (!orb) return;
  mountThinkingOrb(orb.orb_state, orb.variant, orb.detail);
  const detail = $("#orb-detail");
  if (detail && !["working", "thinking", "transcribing"].includes(String(orb.orb_state))) {
    detail.textContent = orb.detail || "—";
  }
  const meta = $("#orb-meta");
  if (meta) meta.textContent = `STATE ${String(orb.state).toUpperCase()} · UPDATED ${fmtTime(orb.updated)} · THINKING ORBS`;
}

function renderStt(stt) {
  if (!stt) return;
  const set = (id, val) => { const el = $(id); if (el) el.textContent = val; };
  const ready = stt.ready === true;
  const provider = stt.provider || "hex";
  set("#wake-stt", ready ? `${provider} ${stt.version || ""} · ready`.trim() : `${provider} · ${stt.state || "unavailable"}`);
  set("#v-stt-state", ready ? "ready (local)" : String(stt.state || "unavailable"));
  set("#v-stt-model", `${stt.model || "—"}${stt.version ? ` · hex ${stt.version}` : ""}`);
  const pill = $("#stt-pill");
  if (pill) {
    pill.textContent = ready ? "READY" : String(stt.state || "offline").toUpperCase();
    pill.className = "pill " + (ready ? "ok" : "warn");
  }
}

function renderWake(w) {
  if (!w) return;
  const set = (id, val) => { const el = $(id); if (el) el.textContent = val; };
  set("#wake-word", w.wake_word || "jarvis");
  set("#wake-listening", w.listening ? "yes" : "no");
  set("#wake-chunks", w.chunks ?? 0);
  set("#wake-bytes", fmtBytes(w.bytes));
  set("#v-enabled", w.enabled ? "enabled" : "disabled");
  set("#v-listening", w.listening ? "yes" : "no");
  set("#v-word", w.wake_word || "jarvis");
  set("#v-chunks", w.chunks ?? 0);
  set("#v-bytes", fmtBytes(w.bytes));
  set("#v-last", w.last_feed_iso || "never");
  set("#v-wake", fmtTime(w.last_wake_at));
  renderStt(w.stt);
}

async function refreshStatus() {
  try {
    const r = await fetch("/api/status", { cache: "no-store" });
    if (!r.ok) throw new Error("status " + r.status);
    const data = await r.json();
    renderOrb(data.orb);
    renderWake(data.voice);
  } catch (err) {
    const d = $("#orb-detail");
    if (d) d.textContent = "Server unreachable — retrying…";
  }
}

async function refreshHealth() {
  try {
    const r = await fetch("/api/health", { cache: "no-store" });
    if (!r.ok) throw new Error("health " + r.status);
    const data = await r.json();
    renderOrb(data.orb);
    renderWake(data.voice);
    const vi = data.voice_identity || {};
    const vEl = $("#wake-voice");
    if (vEl) vEl.textContent = vi.persona ? `${vi.persona} · ${vi.language || ""}` : "—";
    const sky = data.skydive || {};
    const sEl = $("#wake-skydive");
    if (sEl) sEl.textContent = sky.installed ? `${sky.cli} · ${sky.mode}` : "not installed";
    const hint = $("#recovery-hint");
    if (hint) {
      hint.textContent = data.recovery || "";
      hint.hidden = !data.recovery;
    }
    const fv = $("#footer-ver");
    if (fv) fv.textContent = "v" + (data.version || "1.0.0");
    const pill = $("#health-pill");
    if (pill) {
      if (!data.degraded) {
        pill.textContent = "ALL SYSTEMS GO";
        pill.className = "pill ok";
      } else {
        pillarCheck(pill, data.issues.length);
      }
    }
    const list = $("#service-list");
    if (list && data.services) {
      const gq = data.gateway_quota || null;
      list.innerHTML = Object.values(data.services).map((s) => {
        const badgeCls = ["ok", "auth-required", "unresponsive", "degraded", "down"].includes(s.state) ? s.state : "degraded";
        const extra = s.state === "auth-required" ? " · auth" : "";
        const quota = gq && s.name === "omniroute"
          ? ` · Kilo ${gq.used_last_hour}/${gq.hourly_limit}/h · fallback ${gq.fallback_attempts_last_hour}`
          : "";
        return `<div class="service-item">
          <div class="service-name">${esc(s.name)} <span style="color:var(--muted);font-size:9px">:${esc(String((s.url || "").split(":").pop()))}</span></div>
          <div class="badge ${badgeCls}">${esc(String(s.state).toUpperCase() + extra)}</div>
          <div class="service-role">${esc(s.role || "")}${s.latency_ms != null ? ` · ${s.latency_ms}ms` : ""}${quota ? esc(quota) : ""}${s.error ? ` · ${esc(s.error)}` : ""}</div>
        </div>`;
      }).join("");
    }
  } catch (err) {
    const pill = $("#health-pill");
    if (pill) { pill.textContent = "SERVER OFFLINE"; pill.className = "pill bad"; }
  }
}

function pillarCheck(pill, n) {
  pill.textContent = `${n} DEGRADED`;
  pill.className = n > 1 ? "pill bad" : "pill warn";
}

// Chat ------------------------------------------------------------------
function addMessage(role, text, meta, extraClass = "") {
  const log = $("#chat-log");
  if (!log) return;
  const empty = $("#chat-empty");
  if (empty) empty.remove();
  const div = document.createElement("div");
  div.className = `msg ${role} ${extraClass}`.trim();
  div.innerHTML = `<span class="msg-body">${simpleMd(text)}</span>${meta ? `<span class="msg-meta">${esc(meta)}</span>` : ""}`;
  log.appendChild(div);
  log.scrollTop = log.scrollHeight;
  return div;
}

function simpleMd(s) {
  return esc(String(s || ""))
    .replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>")
    .replace(/`([^`]+)`/g, "<code>$1</code>")
    .replace(/\n/g, "<br>");
}

async function loadChatHistory() {
  try {
    const r = await fetch("/api/chat", { cache: "no-store" });
    if (!r.ok) return;
    const data = await r.json();
    const log = $("#chat-log");
    if (!log || !Array.isArray(data.messages)) return;
    const existing = log.querySelectorAll(".msg").length;
    if (existing > 0) return;
    if (data.messages.length === 0) return;
    const empty = $("#chat-empty");
    if (empty) empty.remove();
    for (const m of data.messages) {
      addMessage(m.role, m.content, `${(m.agent || "jarvis").toUpperCase()} · ${fmtTime(m.at)}${m.source ? " · " + m.source : ""}`, m.agent === "tactical" ? "tactical" : "");
    }
  } catch (err) { /* ignore */ }
}

let activeRunId = "";

function speakSentence(text) {
  try {
    if (!("speechSynthesis" in window) || !localStorage.getItem("jarvis_hud_tts", "1")) return;
    const u = new SpeechSynthesisUtterance(text);
    u.lang = "en-GB"; u.rate = 0.98; u.pitch = 0.92;
    speechSynthesis.speak(u);
  } catch (_) {}
}

async function sendChat(message) {
  if (!message.trim() || activeReplying) return;
  activeReplying = true;
  const btn = $("#chat-send"), stopBtn = $("#chat-stop");
  if (btn) btn.disabled = true;
  if (stopBtn) stopBtn.hidden = false;
  addMessage("user", message, `YOU · ${new Date().toLocaleTimeString()}`);
  const bubble = addMessage("assistant", "", "STREAMING…", `${currentAgent === "tactical" ? "tactical" : ""}`);
  const bodyEl = bubble?.querySelector(".msg-body") || bubble;
  let acc = "", spokenTo = 0;
  try {
    const r = await fetch("/api/chat/stream", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ message, agent: currentAgent, mode: mcuChatMode }),
    });
    if (!r.ok || !r.body) throw new Error("stream unavailable");
    const reader = r.body.getReader();
    const dec = new TextDecoder();
    let buf = "";
    const handle = (event, data) => {
      if (event === "meta") {
        activeRunId = data.run_id || "";
      } else if (event === "delta") {
        acc += String(data || "");
        if (bodyEl) bodyEl.innerHTML = esc(acc) + '<span class="tok-fade">▌</span>';
        const log = $("#chat-log"); if (log) log.scrollTop = log.scrollHeight;
        const sentences = acc.match(/[^.!?\n]+[.!?\n]/g) || [];
        if (sentences.length > spokenTo) {
          speakSentence(sentences[spokenTo].trim());
          spokenTo = sentences.length;
        }
      } else if (event === "done" || event === "stopped") {
        if (bodyEl) bodyEl.innerHTML = simpleMd(acc || "Stopped, sir.");
        if (bubble) {
          const meta = bubble.querySelector(".msg-meta");
          if (meta) meta.textContent = `${String(currentAgent).toUpperCase()} · ${data.source || "local"}${event === "stopped" ? " · STOPPED" : ""}`;
        }
        if (event === "done" && spokenTo === 0) speakSentence(acc.slice(0, 400));
      }
    };
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buf += dec.decode(value, { stream: true });
      let idx;
      while ((idx = buf.indexOf("\n\n")) !== -1) {
        const block = buf.slice(0, idx);
        buf = buf.slice(idx + 2);
        let ev = "message", payload = "";
        for (const line of block.split("\n")) {
          if (line.startsWith("event: ")) ev = line.slice(7).trim();
          else if (line.startsWith("data: ")) payload = line.slice(6);
        }
        if (!payload) continue;
        try { handle(ev, JSON.parse(payload)); } catch (_) {}
      }
    }
  } catch (err) {
    if (bodyEl) bodyEl.textContent = "HUD could not reach the local server: " + err.message;
  } finally {
    activeReplying = false;
    activeRunId = "";
    if (btn) btn.disabled = false;
    if (stopBtn) stopBtn.hidden = true;
    refreshStatus();
  }
}

let stopBtnHandlerAttached = false;
if (!stopBtnHandlerAttached) {
  stopBtnHandlerAttached = true;
  $("#chat-stop")?.addEventListener("click", async () => {
    try { await fetch("/api/stop", { method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify(activeRunId ? { run_id: activeRunId } : {}) }); } catch (_) {}
    try { speechSynthesis.cancel(); } catch (_) {}
  });
}

$("#chat-form")?.addEventListener("submit", (e) => {
  e.preventDefault();
  const input = $("#chat-input");
  const val = input.value;
  input.value = "";
  sendChat(val);
});

$("#voice-form")?.addEventListener("submit", async (e) => {
  e.preventDefault();
  const input = $("#voice-input");
  const val = input.value.trim();
  if (!val) return;
  const box = $("#voice-reply");
  if (box) box.textContent = "…";
  try {
    const r = await fetch("/api/voice/turn", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ text: val, agent: currentAgent }),
    });
    const data = await r.json();
    if (box) box.textContent = data.reply || data.error || "No response";
  } catch (err) {
    if (box) box.textContent = "Error: " + err.message;
  }
});

// Voice / wake ----------------------------------------------------------
async function triggerWake() {
  try {
    await fetch("/api/voice/wake", { method: "POST", headers: { "Content-Type": "application/json" }, body: "{}" });
    refreshStatus();
  } catch (err) { /* ignore */ }
}

async function sendTestChunk() {
  try {
    const chunk = new Uint8Array(2048);
    chunk.fill(0x7f);
    await fetch("/api/voice/wake-watch/feed-audio", {
      method: "POST",
      headers: { "Content-Type": "application/octet-stream" },
      body: chunk,
    });
    refreshStatus();
  } catch (err) { /* ignore */ }
}

$("#btn-wake")?.addEventListener("click", triggerWake);
$("#btn-feed")?.addEventListener("click", sendTestChunk);

// Local STT (Hex) --------------------------------------------------------
$("#stt-form")?.addEventListener("submit", async (e) => {
  e.preventDefault();
  const fileInput = $("#stt-file");
  const langInput = $("#stt-language");
  const box = $("#stt-reply");
  const btn = $("#stt-send");
  const file = fileInput?.files?.[0];
  if (!file) {
    if (box) box.textContent = "Choose an audio or video file first.";
    return;
  }
  if (box) box.textContent = `Transcribing ${file.name} locally with Hex…`;
  if (btn) btn.disabled = true;
  try {
    const buf = await file.arrayBuffer();
    const params = new URLSearchParams();
    if (file.name) params.set("filename", file.name);
    const lang = (langInput?.value || "").trim();
    if (lang) params.set("language", lang);
    const url = "/api/voice/transcribe" + (params.toString() ? "?" + params.toString() : "");
    const r = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": file.type || "application/octet-stream" },
      body: buf,
    });
    const data = await r.json();
    if (!r.ok || !data.ok) {
      if (box) box.textContent = (data.error || `Transcription failed (HTTP ${r.status})`) + (data.code ? `\n[${data.code}]` : "");
    } else if (data.no_speech) {
      if (box) box.textContent = "No speech detected. [" + (data.code || "no-speech") + "]";
    } else {
      const meta = [data.provider || "hex", data.model || "", data.latency_ms != null ? data.latency_ms + "ms" : ""].filter(Boolean).join(" · ");
      if (box) box.textContent = `${data.text}\n\n[${meta}]`;
    }
  } catch (err) {
    if (box) box.textContent = "Error: " + err.message;
  } finally {
    if (btn) btn.disabled = false;
  }
});

// Docs ------------------------------------------------------------------
async function loadDoc(name) {
  const view = $("#doc-view");
  if (!view) return;
  view.textContent = "Loading " + name + "…";
  try {
    const r = await fetch("/api/docs?name=" + encodeURIComponent(name), { cache: "no-store" });
    if (!r.ok) throw new Error("HTTP " + r.status);
    view.textContent = await r.text();
  } catch (err) {
    view.textContent = "Could not load document: " + err.message;
  }
}

$$("#doc-buttons .btn").forEach((btn) => {
  btn.addEventListener("click", () => loadDoc(btn.dataset.doc));
});

// Files -----------------------------------------------------------------
let fsCurrentPath = "";

async function loadFs(path = "") {
  const list = $("#fs-list");
  const pathEl = $("#fs-path");
  if (!list) return;
  try {
    const url = "/api/fs/list" + (path ? "?path=" + encodeURIComponent(path) : "");
    const r = await fetch(url, { cache: "no-store" });
    const data = await r.json();
    if (!data.ok) throw new Error(data.error || "error");
    fsCurrentPath = data.path;
    if (pathEl) pathEl.textContent = data.path;
    const rows = [];
    if (data.parent) {
      rows.push(`<button class="fs-item fs-up" data-dir="${esc(data.parent)}">↩ ..</button>`);
    }
    for (const entry of data.entries || []) {
      rows.push(`<button class="fs-item ${entry.type === "dir" ? "dir" : ""}" data-${entry.type === "dir" ? "dir" : "file"}="${esc(entry.path)}">
        <span>${entry.type === "dir" ? "▸ " : "· "}${esc(entry.name)}</span>
        <span class="fs-size">${entry.type === "dir" ? "DIR" : fmtBytes(entry.size)}</span>
      </button>`);
    }
    list.innerHTML = rows.join("") || `<div class="hint">Empty directory</div>`;
    $$("#fs-list [data-dir]").forEach((el) => el.addEventListener("click", () => loadFs(el.dataset.dir)));
  } catch (err) {
    list.innerHTML = `<div class="hint">Cannot list directory: ${esc(err.message)}</div>`;
  }
}

// Self-heal -------------------------------------------------------------
async function loadSelfHeal(force = false) {
  const summary = $("#sh-summary");
  const issuesEl = $("#sh-issues");
  const pill = $("#sh-pill");
  try {
    const r = await fetch(force ? "/api/selfheal/run" : "/api/selfheal/status", { cache: "no-store" });
    const data = await r.json();
    const total = Object.keys(data.services || {}).length;
    const issues = data.issues || [];
    if (pill) {
      pill.textContent = issues.length === 0 ? "HEALTHY" : `${issues.length} ISSUE${issues.length === 1 ? "" : "S"}`;
      pill.className = "pill " + (issues.length === 0 ? "ok" : "warn");
    }
    if (summary) {
      summary.innerHTML = `
        <div><span>Checked</span><b>${esc(data.time || "—")}</b></div>
        <div><span>Services</span><b>${total - issues.length} / ${total} ok</b></div>
        <div><span>HUD service</span><b>ok</b></div>
        <div><span>Mode</span><b>read-only checks</b></div>`;
    }
    if (issuesEl) {
      if (!issues.length) {
        issuesEl.innerHTML = `<div class="hint">No degraded services detected.</div>`;
      } else {
        issuesEl.innerHTML = issues.map((s) => `<div class="issue"><b>${esc(s.name || s.service || "service")} — ${esc(s.state || "degraded")}</b><small>${esc(s.error || s.url || "")}</small></div>`).join("");
      }
    }
  } catch (err) {
    if (summary) summary.innerHTML = `<div><span>Error</span><b>${esc(err.message)}</b></div>`;
  }
}

$("#btn-selfheal")?.addEventListener("click", () => loadSelfHeal(true));

// Boot ------------------------------------------------------------------
function boot() {
  updateClock();
  setInterval(updateClock, 1000);
  setAgent(currentAgent);
  const path = location.pathname;
  const view = VIEW_ROUTES[path] || "hud";
  setView(view);
  refreshStatus();
  refreshHealth();
  serviceTimer = setInterval(() => {
    refreshStatus();
    if (currentView === "hud") refreshHealth();
  }, 4000);
  setInterval(() => { if (currentView === "hud") refreshHealth(); }, 12000);
}

boot();

// ── MCU / Mark VII · Mark LV tactical layer ────────────────────────────
const MCU_THEMES = ["mk7", "mklv", "crimson", "emerald", "arctic", "violet"];
const THEME_LABELS = { mk7: "MK VII", mklv: "MK LV", crimson: "CRIMSON", emerald: "EMERALD", arctic: "ARCTIC", violet: "VIOLET" };
let mcuTheme = MCU_THEMES.includes(localStorage.getItem("jarvis_mcu_theme")) ? localStorage.getItem("jarvis_mcu_theme") : "mk7";
let orbControl = null;
let powersave = localStorage.getItem("jarvis_hud_powersave", "0") === "1";

function applyMcuTheme(t) {
  mcuTheme = MCU_THEMES.includes(t) ? t : "mk7";
  document.documentElement.setAttribute("data-mcu-theme", mcuTheme);
  localStorage.setItem("jarvis_mcu_theme", mcuTheme);
  const btn = $("#mcu-theme");
  if (btn) btn.textContent = THEME_LABELS[mcuTheme];
  // APK McuHudView maps warm palettes to MK LV, cool palettes to MK VII.
  const apkTheme = (mcuTheme === "mklv" || mcuTheme === "crimson") ? "mklv" : "mk7";
  try { window.JarvisNative?.setMcuTheme?.(apkTheme); } catch (_) {}
}
function applyPowersave(on) {
  powersave = !!on;
  document.body.classList.toggle("mcu-powersave", powersave);
  localStorage.setItem("jarvis_hud_powersave", powersave ? "1" : "0");
  try { orbControl?.setPaused?.(powersave); } catch (_) {}
}
function mcuBoot() {
  document.body.classList.remove("mcu-boot");
  void document.body.offsetWidth;
  document.body.classList.add("mcu-boot");
  setTimeout(() => document.body.classList.remove("mcu-boot"), 1400);
  const d = $("#orb-detail");
  if (d) d.textContent = "Systems online. Good " + (new Date().getHours() < 12 ? "morning" : new Date().getHours() < 18 ? "afternoon" : "evening") + ", sir.";
}
applyMcuTheme(mcuTheme);
applyPowersave(powersave);
$("#mcu-theme")?.addEventListener("click", () => applyMcuTheme(MCU_THEMES[(MCU_THEMES.indexOf(mcuTheme) + 1) % MCU_THEMES.length]));
document.addEventListener("keydown", (e) => {
  if (e.key.toLowerCase() === "b" && !/input|textarea/i.test(document.activeElement?.tagName || "")) mcuBoot();
});

function mcuSet(id, text) {
  const el = document.getElementById(id);
  if (el) el.textContent = text;
}

async function refreshMcuTelemetry() {
  try {
    const [h, s] = await Promise.all([
      fetch("/api/health", { cache: "no-store" }).then(r => r.json()),
      fetch("/api/stt", { cache: "no-store" }).then(r => r.json()).catch(() => ({})),
    ]);
    const gw = (h.services || {}).omniroute || {};
    mcuSet("mcu-stt", "STT " + (s.state || "—").toUpperCase());
    mcuSet("mcu-gw", "GW " + (gw.state || "—").toUpperCase());
    const up = Number(h.uptime_s || 0);
    mcuSet("mcu-up", "UP " + (up >= 3600 ? (up / 3600).toFixed(1) + "h" : Math.round(up / 60) + "m"));
    if (navigator.getBattery) {
      try { const b = await navigator.getBattery(); mcuSet("mcu-pwr", "PWR " + Math.round(b.level * 100) + "%"); }
      catch (_) { mcuSet("mcu-pwr", "PWR OK"); }
    } else {
      mcuSet("mcu-pwr", "PWR " + (h.degraded ? "NOMINAL" : "FULL"));
    }
  } catch (_) {}
}
refreshMcuTelemetry();
setInterval(refreshMcuTelemetry, 15000);

function mcuDrawer(title, text) {
  const drawer = $("#mcu-drawer");
  if (!drawer) return;
  mcuSet("mcu-drawer-title", title);
  const out = $("#mcu-output");
  if (out) { out.hidden = false; out.textContent = text; }
  const custom = $("#mcu-drawer-custom");
  if (custom) { custom.hidden = true; custom.replaceChildren(); }
  drawer.hidden = false;
}
$("#mcu-drawer-close")?.addEventListener("click", () => {
  const d = $("#mcu-drawer"); if (d) d.hidden = true;
});
document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") { const d = $("#mcu-drawer"); if (d) d.hidden = true; }
});

async function mcuAction(action) {
  const q = ($("#mcu-query")?.value || "").trim();
  const pill = $("#mcu-mode-pill");
  if (pill) pill.textContent = action.toUpperCase();
  try {
    if (action === "skills") return await openSkillsDrawer();
    if (action === "theme") { applyMcuTheme(MCU_THEMES[(MCU_THEMES.indexOf(mcuTheme) + 1) % MCU_THEMES.length]); return mcuDrawer("HUD THEME", "Palette: " + THEME_LABELS[mcuTheme]); }
    if (action === "rails") {
      return mcuDrawer("TACTICAL RAILS",
        "TIMELINE / TASKS\n" + (($("#mcu-timeline")?.innerText) || "—") +
        "\n\nTELEMETRY\n" + (($("#mcu-telemetry")?.innerText) || "—") +
        "\n\nGOALS\n" + (($("#mcu-goals")?.innerText) || "—") +
        "\n\nPROCESSING LOG\n" + (($("#mcu-log")?.innerText) || "—"));
    }
    if (action === "reconnect") {
      try { await fetch("/api/selfheal/run", { method: "POST", headers: { "Content-Type": "application/json" }, body: "{}" }); } catch (_) {}
      refreshHealth();
      return mcuDrawer("FIX CONNECTION", "Self-heal probe re-run. If OmniRoute remains unresponsive, on the Termux host run:\nbash /sdcard/Download/termux-config/jarvis_recover.sh");
    }
    if (action === "language") {
      applyHudLang(hudLang === "en-GB" ? "bn-IN" : "en-GB");
      return mcuDrawer(" LANGUAGE / VOICE", `TTS language: ${LANG_LABELS[hudLang]} (${hudLang})`);
    }
    if (action === "music") {
      try {
        if (window.JarvisNative?.openUrl) window.JarvisNative.openUrl("spotify:");
        else location.href = "spotify:";
      } catch (_) {}
      return mcuDrawer("MUSIC HANDOFF", "Opening Spotify via device deep link (spotify:). No Spotify credentials are stored by this stack.");
    }
    if (action === "powersave") { applyPowersave(!powersave); return mcuDrawer("POWER SAVE", powersave ? "ON · canvas throttled ~11 fps, scanlines off" : "OFF · full particle animation"); }
    if (action === "boot") { mcuBoot(); return mcuDrawer("CINEMATIC BOOT", "Systems online, sir. Press B to replay."); }
    if (action === "focus") {
      const cur = (window.JarvisNative?.isFocusMode?.()) ? false : true;
      window.JarvisNative?.setFocusMode?.(cur);
      return mcuDrawer("FOCUS MODE", cur
        ? "Focus ON · minimal polling · zero orb animation inside the native app.\nUse the APK Edge Beacon for the Command Dock."
        : "Focus OFF · full telemetry active.");
    }
    if (action === "undo") {
      const d = await fetch("/api/undo", { method: "POST", headers: { "Content-Type": "application/json" }, body: "{}" }).then(r => r.json());
      return mcuDrawer("UNDO", d.ok ? "Restored last reversible action: " + plain(d.undone) : plain(d.error || "Undo stack empty"));
    }
    if (action === "audit") {
      const d = await fetch("/api/audit?limit=50", { cache: "no-store" }).then(r => r.json());
      const lines = (d.entries || []).map(e => `${plain(e.at)}  ${plain(e.tier)}  ${plain(e.action)}  ${plain(e.detail)} → ${plain(e.outcome)}`);
      return mcuDrawer("ACTION AUDIT TRAIL", lines.join("\n") || "No actions logged yet.");
    }
    if (action === "tasks" || action === "approvals") {
      const [dk, ap] = await Promise.all([
        fetch("/api/desk", { cache: "no-store" }).then(r => r.json()),
        fetch("/api/approvals", { cache: "no-store" }).then(r => r.json()),
      ]);
      const tasks = (dk.tasks || []).map(t => `${t.done ? "[x]" : "[ ]"} ${plain(t.text)}`).join("\n");
      const notes = (dk.notes || []).map(n => "• " + plain(n.text)).join("\n");
      const appr = (ap.approvals || []).map(a => `${plain(a.id)} ${plain(a.tier)} ${plain(a.action)}: ${plain(a.detail)}`).join("\n");
      return mcuDrawer("DESK · TASKS / NOTES / APPROVALS",
        `TASKS\n${tasks || "  none"}\n\nNOTES\n${notes || "  none"}\n\nPENDING APPROVALS\n${appr || "  none"}`);
    }
    if (action === "memories") {
      const d = await fetch("/api/memory", { cache: "no-store" }).then(r => r.json());
      const lines = (d.entries || []).map(m => `[${plain(m.tier || "working")}/${plain(m.category || "note")}] ${plain(m.key)}: ${plain(m.value)}`);
      return mcuDrawer("MEMORY CORE", lines.join("\n") || "No stored memories yet. Say 'remember …' to note something.");
    }
    if (action === "index") {
      const d = await fetch("/api/index?q=" + encodeURIComponent(q) + "&limit=8", { cache: "no-store" }).then(r => r.json());
      const lines = (d.hits || []).map(h => `${plain(h.path)}:${h.line} [${h.score}]\n  ${plain(h.snippet)}`);
      return mcuDrawer("LOCAL SEMANTIC INDEX · " + d.files + " FILES", lines.join("\n\n") || "No hits.");
    }
    if (action === "context") {
      const d = await fetch("/api/context?q=" + encodeURIComponent(q), { cache: "no-store" }).then(r => r.json());
      const hits = (d.index_hits || []).map(h => `  ${plain(h.path)}:${h.line} — ${plain(h.snippet)}`).join("\n");
      const mem = (d.pinned_memories || []).map(m => `  [${plain(m.tier || "working")}] ${plain(m.key)}: ${plain(m.value)}`).join("\n");
      return mcuDrawer("CONTEXT BRIDGE", `${plain(d.mode)}\n\nINDEX:\n${hits || "  (none)"}\n\nPINNED MEMORY:\n${mem || "  (none)"}\n\nSTACK:\n${JSON.stringify(d.stack || {}, null, 2)}`);
    }
    if (action === "cyber") {
      const d = await fetch("/api/cyber/scan", { cache: "no-store" }).then(r => r.json());
      const findings = (d.findings || []).map(f => `${plain(f.path)}:${f.line} [${plain(f.rule)}] ${plain(f.snippet)}`).join("\n");
      return mcuDrawer("CYBER PROTECTION", `clean: ${d.clean}\nscanned_files: ${d.scanned_files}\nmode: ${plain(d.mode)}\n\n${findings || "No unsafe patterns detected."}`);
    }
    if (action === "map") {
      const d = await fetch("/api/stack/map", { cache: "no-store" }).then(r => r.json());
      return mcuDrawer("CANONICAL STACK MAP · " + plain(d.theme), JSON.stringify(d.canonical_owners || {}, null, 2));
    }
    if (action === "brief") {
      const d = await fetch("/api/briefing", { cache: "no-store" }).then(r => r.json());
      return mcuDrawer("TACTICAL BRIEFING", `${plain(d.salutation)}\n${plain(d.time)}\n\nSUGGESTIONS:\n${(d.suggestions || []).map(s => "• " + plain(s)).join("\n")}\n\nISSUES: ${(d.issues || []).join(", ") || "none"}`);
    }
    if (action === "draft") {
      const path = window.prompt("MCU Draft — document path:", "README.md");
      if (!path) return;
      const instruction = window.prompt("MCU Draft — reviewable note to append (no code/shell/secrets):", "");
      if (!instruction) return;
      const body = JSON.stringify({ path, instruction });
      const preview = await fetch("/api/draft", { method: "POST", headers: { "Content-Type": "application/json" }, body }).then(r => r.json());
      if (!preview.ok || !preview.review) return mcuDrawer("DRAFT PREVIEW", plain(preview.error || "Preview unavailable"));
      mcuDrawer("DRAFT PREVIEW · " + plain(preview.path), preview.diff);
      if (!window.confirm("Apply this reviewed draft? A backup is saved first.")) return;
      const applied = await fetch("/api/draft", { method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ path, instruction, confirm: true }) }).then(r => r.json());
      mcuDrawer("DRAFT APPLIED", applied.ok ? "Applied to " + plain(applied.path) + " (" + applied.bytes + " bytes)" : plain(applied.error));
    }
  } catch (e) {
    mcuDrawer("TACTICAL ERROR", plain(e.message));
  } finally {
    if (pill) pill.textContent = "READY";
  }
}

$$("[data-mcu]").forEach(btn => btn.addEventListener("click", () => mcuAction(btn.dataset.mcu)));

// ── Skill Forge + guarded collective distillation review UI ─────────────
// Untrusted strings (skill names, prompts, memory-derived evidence) are only ever
// rendered via createElement/textContent/value — never innerHTML. Nothing saves
// without an explicit user confirmation on POST /api/skills.
function skillNode(tag, className, text) {
  const el = document.createElement(tag);
  if (className) el.className = className;
  if (text !== undefined && text !== null) el.textContent = String(text);
  return el;
}

async function openSkillsDrawer(initialStatus = "") {
  const drawer = $("#mcu-drawer");
  const host = $("#mcu-drawer-custom");
  const out = $("#mcu-output");
  if (!drawer || !host) return;
  mcuSet("mcu-drawer-title", "SKILL FORGE · GUARDED DISTILLATION");
  if (out) { out.hidden = true; out.textContent = ""; }
  host.hidden = false;
  host.replaceChildren();
  drawer.hidden = false;

  const statusEl = skillNode("div", "mcu-skill-status", initialStatus || "Loading saved skills…");
  if (initialStatus) statusEl.classList.add("ok");
  const listSub = skillNode("div", "mcu-skill-subhead", "SAVED SKILLS");
  const listBox = skillNode("div", "mcu-skill-list");

  const controls = skillNode("div", "mcu-skill-controls");
  const minLabel = skillNode("label", "mcu-skill-inline", "Min uses ");
  const minInput = document.createElement("input");
  minInput.type = "number";
  minInput.min = "1";
  minInput.max = "20";
  minInput.value = "2";
  minInput.className = "mcu-skill-input mcu-skill-num";
  minInput.setAttribute("aria-label", "Minimum memory uses");
  minLabel.appendChild(minInput);

  const nameInput = document.createElement("input");
  nameInput.type = "text";
  nameInput.maxLength = 48;
  nameInput.placeholder = "Optional draft name";
  nameInput.setAttribute("aria-label", "Optional draft skill name");
  nameInput.className = "mcu-skill-input";
  nameInput.style.flex = "1 1 180px";

  const distillBtn = skillNode("button", "mcu-btn", "DISTILL DRAFT");
  distillBtn.type = "button";
  controls.appendChild(minLabel);
  controls.appendChild(nameInput);
  controls.appendChild(distillBtn);

  const hint = skillNode("div", "mcu-skill-hint",
    "Recurring non-sensitive memories become a review-only draft. Approval, privacy, secret, and security material is refused. Nothing saves until you explicitly confirm.");
  const reviewHost = skillNode("div");

  host.appendChild(statusEl);
  host.appendChild(listSub);
  host.appendChild(listBox);
  host.appendChild(controls);
  host.appendChild(hint);
  host.appendChild(reviewHost);

  let existingNames = [];

  async function fetchExistingSkills() {
    const r = await fetch("/api/skills", { cache: "no-store" });
    const d = await r.json().catch(() => ({}));
    if (!r.ok || d.ok === false) throw new Error(plain(d.error || ("HTTP " + r.status)));
    return Array.isArray(d.skills) ? d.skills : [];
  }

  async function refreshSkillList(showStatus) {
    try {
      const skills = await fetchExistingSkills();
      existingNames = skills.map(s => plain(s.name).toLowerCase());
      listSub.textContent = "SAVED SKILLS (" + skills.length + ")";
      listBox.replaceChildren();
      if (!skills.length) {
        listBox.appendChild(skillNode("div", "mcu-skill-row-prompt", "No skills forged yet."));
      } else {
        for (const s of skills) {
          const row = skillNode("div", "mcu-skill-row");
          row.appendChild(skillNode("div", "mcu-skill-row-head",
            plain(s.name) + " · runs " + plain(s.runs != null ? s.runs : 0)));
          row.appendChild(skillNode("div", "mcu-skill-row-prompt", plain(s.prompt).slice(0, 200)));
          row.title = plain(s.prompt);
          listBox.appendChild(row);
        }
      }
      if (showStatus && !initialStatus) {
        statusEl.className = "mcu-skill-status";
        statusEl.textContent = "Prompt templates only · review required before any save.";
      }
    } catch (e) {
      statusEl.className = "mcu-skill-status err";
      statusEl.textContent = "Could not load skills: " + plain(e.message);
    }
  }

  function renderDraftCard(item) {
    const card = skillNode("div", "mcu-skill-review");
    const scoreNum = Number(item.composed_score);
    const scoreTxt = (item.composed_score != null && Number.isFinite(scoreNum))
      ? " · score " + scoreNum.toFixed(2) : "";
    card.appendChild(skillNode("div", "mcu-skill-badge", "T2 DRAFT · NOT SAVED" + scoreTxt));

    card.appendChild(skillNode("label", "mcu-skill-label", "Skill name (letters, digits, space, _ . -; max 48)"));
    const nInput = document.createElement("input");
    nInput.type = "text";
    nInput.maxLength = 48;
    nInput.className = "mcu-skill-input";
    nInput.value = plain(item.suggested_name || item.name || "distilled-skill").slice(0, 48);
    card.appendChild(nInput);

    card.appendChild(skillNode("label", "mcu-skill-label", "Prompt template (editable, max 2000 chars)"));
    const pArea = document.createElement("textarea");
    pArea.className = "mcu-skill-textarea";
    pArea.maxLength = 2000;
    pArea.rows = 6;
    pArea.value = plain(item.prompt).slice(0, 2000);
    card.appendChild(pArea);

    const ev = Array.isArray(item.evidence) ? item.evidence : [];
    const evBox = skillNode("div", "mcu-skill-evidence");
    evBox.appendChild(skillNode("div", "mcu-skill-label", "Evidence (" + ev.length + " memories)"));
    if (!ev.length) {
      evBox.appendChild(skillNode("div", "", "No evidence keys supplied."));
    } else {
      for (const e of ev.slice(0, 50)) {
        const cat = e && e.category ? ", " + plain(e.category) : "";
        const uses = e && e.uses != null ? e.uses : 0;
        evBox.appendChild(skillNode("div", "", "• " + plain(e && e.key) + " (uses: " + uses + cat + ")"));
      }
    }
    card.appendChild(evBox);

    const cardMsg = skillNode("div", "mcu-skill-card-msg", "Unsaved draft — no changes made yet.");
    const actions = skillNode("div", "mcu-skill-actions");
    const discardBtn = skillNode("button", "mcu-btn", "DISCARD");
    discardBtn.type = "button";
    discardBtn.addEventListener("click", () => {
      card.remove();
      statusEl.className = "mcu-skill-status";
      statusEl.textContent = "Draft discarded — nothing written.";
    });

    const saveBtn = skillNode("button", "mcu-btn mcu-btn-confirm", "CONFIRM SAVE AS SKILL");
    saveBtn.type = "button";
    saveBtn.addEventListener("click", async () => {
      const n = nInput.value.trim();
      const p = pArea.value.trim();
      if (!n || !p) {
        cardMsg.className = "mcu-skill-card-msg err";
        cardMsg.textContent = "Name and prompt are required.";
        return;
      }
      if (!/^[A-Za-z0-9 _.-]+$/.test(n)) {
        cardMsg.className = "mcu-skill-card-msg err";
        cardMsg.textContent = "Invalid skill name characters (allowed: A-Z a-z 0-9 space _ . -).";
        return;
      }
      if (n.length > 48 || p.length > 2000) {
        cardMsg.className = "mcu-skill-card-msg err";
        cardMsg.textContent = "Name or prompt exceeds length limit.";
        return;
      }
      let overwrites = existingNames.includes(n.toLowerCase());
      try {
        const fresh = await fetchExistingSkills();
        existingNames = fresh.map(s => plain(s.name).toLowerCase());
        overwrites = existingNames.includes(n.toLowerCase());
      } catch (_) {}
      const msg = (overwrites
        ? 'OVERWRITE existing skill "' + n + '" with this reviewed prompt (' + p.length + " chars)?"
        : 'Save reviewed skill "' + n + '" (' + p.length + " chars)?")
        + "\n\nPrompt template only — no code execution. Writes to /api/skills.";
      if (!window.confirm(msg)) {
        cardMsg.className = "mcu-skill-card-msg";
        cardMsg.textContent = "Save cancelled — draft remains unsaved.";
        return;
      }
      saveBtn.disabled = true;
      cardMsg.className = "mcu-skill-card-msg";
      cardMsg.textContent = "Saving…";
      try {
        const r = await fetch("/api/skills", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ name: n, prompt: p }),
        });
        const d = await r.json().catch(() => ({}));
        if (r.ok && d.ok) {
          await openSkillsDrawer('Saved skill "' + n + '" via POST /api/skills'
            + (overwrites ? " (updated existing skill)." : "."));
          return;
        }
        cardMsg.className = "mcu-skill-card-msg err";
        cardMsg.textContent = "Save refused: " + plain(d.error || ("HTTP " + r.status));
      } catch (e) {
        cardMsg.className = "mcu-skill-card-msg err";
        cardMsg.textContent = "Save failed: " + plain(e.message);
      } finally {
        saveBtn.disabled = false;
      }
    });

    actions.appendChild(discardBtn);
    actions.appendChild(saveBtn);
    card.appendChild(actions);
    card.appendChild(cardMsg);
    reviewHost.appendChild(card);
  }

  distillBtn.addEventListener("click", async () => {
    distillBtn.disabled = true;
    reviewHost.replaceChildren();
    statusEl.className = "mcu-skill-status";
    statusEl.textContent = "Distilling recurring memories (review only)…";
    try {
      const minUses = Math.max(1, Math.min(20, parseInt(minInput.value, 10) || 2));
      const payload = { min_uses: minUses };
      const seed = nameInput.value.trim();
      if (seed) payload.name = seed;
      const r = await fetch("/api/skills/distill", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
      });
      const d = await r.json().catch(() => ({}));
      if (!r.ok || !d.ok) {
        statusEl.className = "mcu-skill-status err";
        statusEl.textContent = "Distillation refused: " + plain(d.error || ("HTTP " + r.status));
        return;
      }
      const items = Array.isArray(d.drafts) ? d.drafts : (plain(d.prompt) ? [d] : []);
      if (!items.length) {
        statusEl.textContent = "No qualifying draft yet"
          + (plain(d.reason) ? ": " + plain(d.reason) : ".");
        return;
      }
      statusEl.className = "mcu-skill-status";
      statusEl.textContent = "Draft ready — review and edit below. Nothing has been saved.";
      for (const item of items.slice(0, 10)) renderDraftCard(item);
    } catch (e) {
      statusEl.className = "mcu-skill-status err";
      statusEl.textContent = "Distillation failed: " + plain(e.message);
    } finally {
      distillBtn.disabled = false;
    }
  });

  await refreshSkillList(true);
}

// ── Particle constellation orb + Desk weather + tactical rails ─────────
orbControl = initParticleOrb($("#mcu-particles"), () => mcuTheme, () => mcuState);
try { orbControl?.setPaused?.(powersave); } catch (_) {}

function wxIcon(code) {
  if (code === 0 || code === 1) return "☀";
  if (code >= 95) return "⚡";
  if (code >= 61) return "☂";
  if (code >= 45) return "≋";
  return "◉";
}

async function refreshDeskWeather() {
  try {
    const w = await fetch("/api/weather", { cache: "no-store" }).then(r => r.json());
    if (!w.ok) return;
    const t = $("#wx-temp"), c = $("#wx-condition"), l = $("#wx-loc"), m = $("#wx-meta"), ic = $("#wx-icon");
    if (t) t.textContent = `${w.temperature_c}°C`;
    if (c) c.textContent = w.condition || "—";
    if (l) l.textContent = w.location || "—";
    if (m) m.textContent = `FEELS ${w.feels_like_c}°C · H ${w.humidity_pct}% · ${w.provider}`;
    if (ic) ic.textContent = wxIcon(w.weather_code);
    const aqi = $("#wx-aqi");
    if (aqi) aqi.textContent = w.us_aqi != null ? `US AQI ${w.us_aqi} · ${w.aqi_label}` : "AQI —";
  } catch (_) {}
}
refreshDeskWeather();

// One canonical device-telemetry consumer: native APK bridge on-device,
// host /api/device/telemetry when opened in a desktop browser. Counts only, no content.
async function refreshDeviceTelemetry() {
  let d = null, source = "HOST";
  try {
    const raw = window.JarvisNative?.getDeviceTelemetry?.();
    if (raw) {
      const parsed = typeof raw === "string" ? JSON.parse(raw) : raw;
      if (parsed && parsed.ok !== false && parsed.battery_pct !== undefined) {
        d = parsed; source = "NATIVE";
      }
    }
  } catch (_) {}
  if (!d) {
    try { d = await fetch("/api/device/telemetry", { cache: "no-store" }).then(r => r.json()); }
    catch (_) { return; }
  }
  if (!d) return;
  const set = (id, v) => { const el = $(id); if (el) el.textContent = v; };
  const fmtMb = (mb) => mb == null || mb < 0 ? "—"
    : mb >= 1024 ? `${(mb / 1024).toFixed(1)}G` : `${Math.round(mb)}M`;
  const fmtPct = (p) => p == null ? "—" : `${Math.round(p)}%`;
  const isHost = source !== "NATIVE" || d.source === "host";
  const hasNotifAccess = !isHost && d.notification_access === true;
  const listenerBound = d.notification_listener_bound !== false;
  set("#dev-source", source);
  set("#dev-call", d.call_state || "—");
  set("#dev-msg", isHost ? "n/a" : (hasNotifAccess ? String(d.message_notifications ?? 0) : "off"));
  set("#dev-notif", isHost ? "n/a" : (hasNotifAccess ? String(d.notification_count ?? 0) : "off"));
  for (const sel of ["#dev-msg-tile", "#dev-notif-tile"]) {
    const tile = $(sel);
    if (!tile) continue;
    tile.classList.toggle("dev-needs-access", !isHost && !hasNotifAccess);
    tile.setAttribute("aria-label", isHost
      ? "Notification counts available in the JARVIS Android app"
      : (hasNotifAccess ? "Notification counts active — tap to open access settings" : "Notification access off — tap to open settings"));
  }
  for (const sel of ["#dev-msg-flag", "#dev-notif-flag"]) {
    const flag = $(sel);
    if (flag) flag.hidden = isHost || hasNotifAccess;
  }
  const note = $("#dev-notif-note");
  if (note) {
    let msg = "", cls = "dev-access-note";
    if (isHost) {
      msg = "Message/notification counts come from the Android APK · tap tiles for details.";
      cls += " info";
    } else if (!hasNotifAccess) {
      msg = "! Notification access off — tap MESSAGES or NOTIFICATIONS to open settings.";
    } else if (!listenerBound) {
      msg = "Access granted · listener binding (tap a tile to reopen settings).";
      cls += " info";
    }
    note.className = cls;
    note.textContent = msg;
    note.hidden = !msg;
  }
  set("#dev-batt", d.battery_pct == null ? "—"
    : `${Math.round(d.battery_pct)}%${d.battery_charging ? " ⚡" : ""}`);
  set("#dev-ram", d.ram_used_mb != null && d.ram_total_mb != null
    ? `${fmtMb(d.ram_used_mb)}/${fmtMb(d.ram_total_mb)}` : fmtMb(d.ram_free_mb));
  set("#dev-cpu", d.cpu_pct != null ? fmtPct(d.cpu_pct)
    : (d.cpu_mhz > 0 ? `${(d.cpu_mhz / 1000).toFixed(1)}G·${d.cpu_cores || "?"}c`
      : `${String(d.cpu_arch || "CPU").replace(/^arm64-v8a$/, "ARM64")}·${d.cpu_cores || "?"}c`));
  set("#dev-gpu", d.gpu_busy_pct != null ? fmtPct(d.gpu_busy_pct) : (d.gpu_name || "—"));
  set("#dev-mem", d.heap_used_mb != null ? fmtMb(d.heap_used_mb) : fmtMb(d.storage_free_mb));
}
refreshDeviceTelemetry();
setInterval(refreshDeviceTelemetry, 5000);
$("#dev-call")?.addEventListener("click", () => {
  try { window.JarvisNative?.openDialer?.(); } catch (_) {}
});
function openNotificationAccessSettings() {
  const note = $("#dev-notif-note");
  const isHost = ($("#dev-source")?.textContent || "HOST") !== "NATIVE";
  if (window.JarvisNative?.openNotificationSettings) {
    try {
      window.JarvisNative.openNotificationSettings();
      if (note) {
        note.className = "dev-access-note info";
        note.textContent = "Opening notification access settings — counts resume within 5s of returning.";
        note.hidden = false;
      }
      return;
    } catch (_) {}
  }
  if (note) {
    note.className = "dev-access-note info";
    note.textContent = isHost
      ? "Notification counts are read on Android by JarvisNotificationCounter. Open JARVIS Deck on the phone and tap a tile to grant access (or Android Settings → Notifications → Notification access → JARVIS Deck)."
      : "Open Android Settings → Notifications → Notification access (or Special app access → Device & app notifications) and enable JARVIS Deck.";
    note.hidden = false;
  }
}
for (const sel of ["#dev-msg-tile", "#dev-notif-tile"]) {
  const tile = $(sel);
  if (!tile) continue;
  tile.addEventListener("click", openNotificationAccessSettings);
  tile.addEventListener("keydown", (e) => {
    if (e.key === "Enter" || e.key === " ") {
      e.preventDefault();
      openNotificationAccessSettings();
    }
  });
}
setInterval(refreshDeskWeather, 600000);

function setBlock(id, lines) {
  const el = document.getElementById(id);
  if (el) el.textContent = Array.isArray(lines) ? lines.join("\n") : String(lines);
}

async function refreshTacticalRails() {
  try {
    const [brief, st, mem, cyber, chat] = await Promise.all([
      fetch("/api/briefing", { cache: "no-store" }).then(r => r.json()).catch(() => ({})),
      fetch("/api/status", { cache: "no-store" }).then(r => r.json()).catch(() => ({})),
      fetch("/api/memory", { cache: "no-store" }).then(r => r.json()).catch(() => ({})),
      fetch("/api/cyber/scan", { cache: "no-store" }).then(r => r.json()).catch(() => ({})),
      fetch("/api/chat", { cache: "no-store" }).then(r => r.json()).catch(() => ({})),
    ]);
    const svc = brief.services || {};
    const issues = brief.issues || [];
    const hero = $("#mcu-hero-metric");
    if (hero) hero.textContent = issues.length ? `ATTENTION · ${issues.join(" / ").toUpperCase()}` : "ALL SYSTEMS NOMINAL";

    if (!$("#mcu-timeline")?.querySelector(".task")) {
      setBlock("mcu-timeline", (brief.suggestions || []).map((s, i) => `${String(i + 1).padStart(2, "0")}:00  ${s}`).join("\n") || "No items.");
    }
    setBlock("mcu-voice-line", `${String(brief.salutation || "STANDBY")}\nWAKE: ${plain((st.voice || {}).wake_word || "jarvis")} · HEX ${plain(((st.voice || {}).stt || {}).state || "—")}\nHOLD SPACE TO TALK · ESC TO STOP`);
    setBlock("mcu-signal", (brief.suggestions || []).map(s => "› " + s).join("\n") || "No signals.");
    setBlock("mcu-telemetry", Object.entries(svc).map(([k, v]) => `● ${k.toUpperCase()} ${String(v.state || "—").toUpperCase()}`).join("\n"));
    const pinned = (mem.entries || []).filter(e => e.pinned).slice(0, 5);
    setBlock("mcu-goals", pinned.length ? pinned.map(e => `● ${plain(e.key)}: ${plain(String(e.value).slice(0, 90))}`).join("\n") : "No pinned goals. Say 'remember …'.");
    const trace = (st.orb || {}).history || [];
    setBlock("mcu-signal", `CYBER ${cyber.clean ? "CLEAN" : "FINDINGS"} · ${cyber.scanned_files || 0} FILES · ORB ${String((st.orb || {}).state || "idle").toUpperCase()}${trace.length ? " · " + plain(String(trace[trace.length - 1].detail || "").slice(0, 60)) : ""}`);
  } catch (_) {}
}
refreshTacticalRails();
setInterval(refreshTacticalRails, 12000);

$$("#mcu-mode-chips [data-mode]").forEach(btn => btn.addEventListener("click", () => {
  mcuChatMode = btn.dataset.mode || "chat";
  $$("#mcu-mode-chips [data-mode]").forEach(b => b.classList.toggle("active", b === btn));
  if (pillSet) pillSet("MODE " + mcuChatMode.toUpperCase());
}));
function pillSet(text) { const p = $("#mcu-mode-pill"); if (p) p.textContent = text; }

$$(".mcu-dock a").forEach(a => a.classList.toggle("active", a.dataset.view === (VIEW_ROUTES[location.pathname] || "hud")));

// ── Live SSE event bus + approval cards + Desk tasks ───────────────────
let activeApproval = null;
async function refreshApprovalCard() {
  try {
    const d = await fetch("/api/approvals", { cache: "no-store" }).then(r => r.json());
    activeApproval = (d.approvals || [])[0] || null;
    const card = $("#mcu-approval");
    if (!card) return;
    card.hidden = !activeApproval;
    if (activeApproval) {
      const t = $("#mcu-approval-tier"), det = $("#mcu-approval-detail");
      if (t) t.textContent = activeApproval.tier || "T2";
      if (det) det.textContent = `${activeApproval.action}: ${activeApproval.detail}`;
    }
  } catch (_) {}
}
async function respondApproval(decision) {
  if (!activeApproval) return;
  try {
    await fetch("/api/approvals/respond", { method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ id: activeApproval.id, decision }) });
  } catch (_) {}
  activeApproval = null;
  const card = $("#mcu-approval"); if (card) card.hidden = true;
  refreshAuditTrail();
}
$("#mcu-approval-allow")?.addEventListener("click", () => respondApproval("allow"));
$("#mcu-approval-deny")?.addEventListener("click", () => respondApproval("deny"));
refreshApprovalCard();

async function refreshAuditTrail() {
  try {
    const d = await fetch("/api/audit?limit=8", { cache: "no-store" }).then(r => r.json());
    const lines = (d.entries || []).map(e => `${plain(e.tier)} ${plain(e.action)} → ${plain(e.outcome)}`);
    setBlock("mcu-log", lines.join("\n") || "Awaiting events…");
  } catch (_) {}
}
refreshAuditTrail();

async function refreshDeskTasks() {
  try {
    const d = await fetch("/api/desk", { cache: "no-store" }).then(r => r.json());
    const tasks = (d.tasks || []).slice(-8);
    const lines = tasks.map(t => {
      const txt = String(t.text || "");
      const badge = t.done ? '<span class="mcu-badge completed">completed</span>'
        : /#high/i.test(txt) ? '<span class="mcu-badge high">high</span>'
        : /#medium/i.test(txt) ? '<span class="mcu-badge medium">medium</span>'
        : /#low/i.test(txt) ? '<span class="mcu-badge low">low</span>' : "";
      return `<div class="task ${t.done ? "done" : ""}"><a data-task="${esc(t.id)}">${t.done ? "[x]" : "[ ]"}</a> <span>${esc(t.text)}</span>${badge}</div>`;
    });
    const el = $("#mcu-timeline");
    if (el && tasks.length) {
      el.innerHTML = lines.join("") + `<div style="margin-top:6px"><input id="desk-task-input" type="text" placeholder="+ Add task…" style="width:100%;font:inherit;background:rgba(6,18,32,.9);border:1px solid var(--line);color:var(--text);padding:4px 6px"></div>`;
      el.querySelectorAll("[data-task]").forEach(a => a.addEventListener("click", async () => {
        await fetch("/api/desk/tasks/toggle", { method: "POST", headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ id: a.dataset.task }) });
        refreshDeskTasks();
      }));
      const inp = $("#desk-task-input");
      inp?.addEventListener("keydown", async (e) => {
        if (e.key !== "Enter" || !inp.value.trim()) return;
        await fetch("/api/desk/tasks", { method: "POST", headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ text: inp.value.trim() }) });
        refreshDeskTasks();
      });
    }
  } catch (_) {}
}
refreshDeskTasks();

// ── Reference greeting, language tile & animated telemetry bars ─────────
let hudUserName = "Sajat Hossain";
let hudLang = localStorage.getItem("jarvis_hud_lang") === "bn-IN" ? "bn-IN" : "en-GB";
const LANG_LABELS = { "en-GB": "English (UK)", "bn-IN": "Bengali" };

function applyHudLang(lang) {
  hudLang = LANG_LABELS[lang] ? lang : "en-GB";
  localStorage.setItem("jarvis_hud_lang", hudLang);
  const el = $("#mcu-lang-label");
  if (el) el.textContent = LANG_LABELS[hudLang];
  try { window.JarvisNative?.setTtsLanguage?.(hudLang); } catch (_) {}
}
applyHudLang(hudLang);
$("#mcu-chrome-btn")?.addEventListener("click", () => {
  try { window.JarvisNative?.toggleChrome?.(); } catch (_) {}
});

function updateGreeting() {
  const h = new Date().getHours();
  const sal = h < 12 ? "Good morning" : h < 18 ? "Good afternoon" : "Good evening";
  const el = $("#mcu-greeting");
  if (el) el.textContent = `${sal}, ${hudUserName}`;
}
updateGreeting();
setInterval(updateGreeting, 60000);

fetch("/api/policy", { cache: "no-store" }).then(r => r.json()).then(d => {
  if (d.user_name) { hudUserName = d.user_name; updateGreeting(); }
  if (Array.isArray(d.languages) && d.languages.includes(hudLang)) applyHudLang(hudLang);
}).catch(() => {});

function renderMetricBars(health) {
  const el = $("#mcu-bars");
  if (!el) return;
  const services = health.services || {};
  const okCount = Object.values(services).filter(s => "ok" === s.state || "auth-required" === s.state).length;
  const total = Math.max(1, Object.keys(services).length);
  const bars = [
    ["SERVICES READY", Math.round(okCount / total * 100), `${okCount}/${total}`],
    ["UPTIME", Math.min(100, Math.round((health.uptime_s || 0) / 3600 * 100)), `${Math.round((health.uptime_s || 0) / 60)}m`],
    ["HEX STT", (health.voice || {}).stt?.state === "ok" ? 100 : 15, String((health.voice || {}).stt?.state || "?")],
  ];
  if (navigator.getBattery) {
    navigator.getBattery().then(b => {
      bars.push(["BATTERY", Math.round(b.level * 100), Math.round(b.level * 100) + "%"]);
      drawBars(bars);
    }).catch(() => drawBars(bars));
  } else drawBars(bars);
  function drawBars(list) {
    el.innerHTML = list.map(([label, pct, val]) =>
      `<div class="mcu-bar"><div class="mcu-bar-head"><span>${plain(label)}</span><b>${plain(val)}</b></div>` +
      `<div class="mcu-bar-track"><div class="mcu-bar-fill" style="width:${Math.max(2, Math.min(100, pct))}%"></div></div></div>`
    ).join("");
  }
}
const origRefreshHealth = refreshHealth;
refreshHealth = async function () {
  await origRefreshHealth();
  try {
    const h = await fetch("/api/health", { cache: "no-store" }).then(r => r.json());
    renderMetricBars(h);
    const hero = $("#mcu-hero-metric"), sub = $("#mcu-hero-sub");
    const ok = Object.values(h.services || {}).filter(s => s.state === "ok" || s.state === "auth-required").length;
    if (hero) hero.textContent = h.degraded ? `${ok}/${Object.keys(h.services || {}).length} NOMINAL` : "ALL SYSTEMS NOMINAL";
    if (sub) sub.textContent = `${String(h.version || "1.0.0").toUpperCase()} · UPTIME ${Math.round((h.uptime_s || 0) / 60)} MIN · J.A.R.V.I.S. UNIFIED CORE`;
    const dot = $("#mcu-link-dot"), banner = $("#mcu-degraded"), btxt = $("#mcu-degraded-text");
    const issues = (h.issues || []).map(i => i.service || i.name || "service");
    if (dot) {
      dot.className = "mcu-link-dot" + (h.degraded ? " degraded" : "");
      dot.textContent = h.degraded ? "●" : "●";
    }
    if (banner) {
      banner.hidden = !h.degraded;
      if (btxt && h.degraded) btxt.textContent = `Local link degraded: ${issues.join(", ")} unresponsive — fast-path still active.`;
    }
  } catch (_) {
    const dot = $("#mcu-link-dot"), banner = $("#mcu-degraded");
    if (dot) dot.className = "mcu-link-dot offline";
    if (banner) { banner.hidden = false; const t = $("#mcu-degraded-text"); if (t) t.textContent = "HUD server unreachable — retrying…"; }
  }
};

if ("EventSource" in window) {
  const es = new EventSource("/api/events");
  es.addEventListener("tick", (ev) => {
    try {
      const d = JSON.parse(ev.data);
      if (d.approvals > 0 && !activeApproval) refreshApprovalCard();
      if (d.audit && d.audit[0]) {
        const a = d.audit[0];
        setBlock("mcu-signal", `› ${a.action} [${a.tier}] → ${a.outcome}`);
      }
    } catch (_) {}
  });
  es.onerror = () => { /* browser auto-reconnects */ };
}
