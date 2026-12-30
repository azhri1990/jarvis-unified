import { mountOrb } from "/ui/vendor/orb-core.js";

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

function setAgent(agent) {
  currentAgent = agent === "ultron" ? "ultron" : "jarvis";
  $$(".agent-toggle").forEach((b) => b.classList.toggle("active", b.dataset.agent === currentAgent));
  const pill = $("#chat-agent-pill");
  if (pill) pill.textContent = currentAgent.toUpperCase();
  const input = $("#chat-input");
  if (input) input.placeholder = `Message ${currentAgent.toUpperCase()}…`;
}

function mountThinkingOrb(orbState, variant, detail) {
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
  if (label) label.textContent = state.toUpperCase();
}

function renderOrb(orb) {
  if (!orb) return;
  mountThinkingOrb(orb.orb_state, orb.variant, orb.detail);
  const detail = $("#orb-detail");
  if (detail) detail.textContent = orb.detail || "—";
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
      list.innerHTML = Object.values(data.services).map((s) => {
        const badgeCls = ["ok", "auth-required", "unresponsive", "degraded", "down"].includes(s.state) ? s.state : "degraded";
        const extra = s.state === "auth-required" ? " · auth" : "";
        return `<div class="service-item">
          <div class="service-name">${esc(s.name)} <span style="color:var(--muted);font-size:9px">:${esc(String((s.url || "").split(":").pop()))}</span></div>
          <div class="badge ${badgeCls}">${esc(String(s.state).toUpperCase() + extra)}</div>
          <div class="service-role">${esc(s.role || "")}${s.latency_ms != null ? ` · ${s.latency_ms}ms` : ""}${s.error ? ` · ${esc(s.error)}` : ""}</div>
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
  div.innerHTML = `${esc(text)}${meta ? `<span class="msg-meta">${esc(meta)}</span>` : ""}`;
  log.appendChild(div);
  log.scrollTop = log.scrollHeight;
  return div;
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
      addMessage(m.role, m.content, `${(m.agent || "jarvis").toUpperCase()} · ${fmtTime(m.at)}${m.source ? " · " + m.source : ""}`, m.agent === "ultron" ? "ultron" : "");
    }
  } catch (err) { /* ignore */ }
}

async function sendChat(message) {
  if (!message.trim() || activeReplying) return;
  activeReplying = true;
  const btn = $("#chat-send");
  if (btn) btn.disabled = true;
  addMessage("user", message, `YOU · ${new Date().toLocaleTimeString()}`);
  try {
    const r = await fetch("/api/chat", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ message, agent: currentAgent }),
    });
    const data = await r.json();
    const meta = `${String(data.agent || currentAgent).toUpperCase()} · ${data.source || "server"}${data.model ? " · " + data.model : ""}${data.latency_ms != null ? " · " + data.latency_ms + "ms" : ""}`;
    addMessage("assistant", data.reply || data.error || "No response", meta, `${currentAgent === "ultron" ? "ultron" : ""} ${data.degraded ? "degraded" : ""}`);
  } catch (err) {
    addMessage("assistant", "HUD could not reach the local server: " + err.message, "ERROR", "degraded");
  } finally {
    activeReplying = false;
    if (btn) btn.disabled = false;
    refreshStatus();
  }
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
