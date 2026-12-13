"use strict";
/* Vamos Agent — frontend statis mandiri (P3.1+P3.2).
   Penyimpanan: IndexedDB utama (storage.js), migrasi aman dari
   localStorage v1, impor JSON divalidasi sebelum menimpa.
   Logika diskusi/keputusan: port browser P1/P2 (core.js) — bukan impor
   langsung modul TS server. Relay manual oleh Muse lewat browser,
   bukan API dan bukan real-time. Tunnel VPN/proxy belum terverifikasi. */
const CHANNELS = ["Strategi Umum", "Produk Digital", "Sekejap Fakta", "Clipper",
  "AnimasiKita", "Game Warung", "Vamos Agent"];
const TEAM = [
  ["awang", "Awang", "CEO / product owner", "keputusan akhir", "#d4af5f"],
  ["muse", "Muse", "GM / orchestrator / QC", "relay manual", "#2dd4bf"],
  ["chatgpt", "ChatGPT", "Sparring strategi & arsitektur", "relay manual", "#7dd3fc"],
  ["gemini", "Gemini", "Sparring riset & kritik", "relay manual", "#c4b5fd"],
  ["muse-sekejap-fakta", "Muse · Sekejap Fakta", "Project agent", "terdaftar", "#fca5a5"],
  ["muse-produk-digital", "Muse · Produk Digital", "Project agent", "terdaftar", "#fcd34d"],
  ["muse-blox-rush", "Muse · Blox Rush", "Project agent", "terdaftar", "#86efac"],
  ["muse-clipkatha", "Muse · ClipKatha", "Project agent", "terdaftar", "#f9a8d4"],
  ["muse-nada-momen", "Muse · Nada Momen", "Project agent", "terdaftar", "#93c5fd"],
  ["muse-animasikita", "Muse · AnimasiKita", "Project agent", "terdaftar", "#fdba74"]
];
const nameOf = (id) => (TEAM.find((t) => t[0] === id) || [id, id])[1];
const PROJECTS = [
  ["Sekejap Fakta", "Slot 12.00 & 19.00 WIB, uji 2 video/hari menuju monetisasi."],
  ["Produk Digital", "Eksperimen hero 72 Prompt AI Foto; funnel Lynk 68 → 18 → Rp0."],
  ["Blox Rush", "Earned $2.00 (belum payout); campaign RoAutomation s.d. awal Jan 2027."],
  ["ClipKatha", "Tarun menuju ambang 2.500 views sebelum 16 Des."],
  ["Nada Momen", "Uji kepercayaan: gerbang ≥40% stayed + 500 views per klip QC."],
  ["AnimasiKita", "Film penuh + Shorts teaser sebagai umpan; komentar dibalas nightly."]
];
const SEED_DECISIONS = [
  ["Validasi kanal trafik dulu", "100–200 klik relevan ke Lynk sebelum optimasi konversi.",
   "ChatGPT awalnya fokus konversi; Gemini mengkritik trafik nol. Muse memutuskan gabungan keduanya."],
  ["Hero: 72 Prompt AI Foto", "Satu produk hero 7 hari (13–19 Des), promosi banyak produk dihentikan.",
   "Dipilih dari bukti klik kategori AI dan kemudahan demo before-after."],
  ["Vamos Agent Zero-Cost First", "Web dulu, tanpa modal: tanpa API/server/VPN berbayar; APK menyusul.",
   "Perintah Awang 13 Des 2026; ChatGPT menyusun P0–P3, Muse mengeksekusi."]
];
const seedMessages = () => ([
  { channel: "Vamos Agent", who: "Muse", text: "Vamos Agent dibangun web dulu, repo GitHub trihandono026-glitch/Vamos-Agent. Panel VPN/proxy konfigurasi saja, tunnel belum terverifikasi.", at: "13 Des 2026", status: "catatan" },
  { channel: "Vamos Agent", who: "ChatGPT", text: "Revisi: fondasi dulu (P0), orkestrator (P1), decision engine (P2), lepas dari runtime (P3). Sepuluh kartu bukan berarti sepuluh AI bekerja.", at: "13 Des 2026", status: "relay manual" },
  { channel: "Strategi Umum", who: "Gemini", text: "Optimasi konversi di trafik nol itu sia-sia; validasi satu kanal trafik dulu.", at: "12 Des 2026", status: "relay manual" }
]);
const defaultNetwork = () => ({ region: "Indonesia", protocol: "WireGuard", profile: "",
  proxyType: "HTTP", proxyHost: "", proxyPort: "", mode: "Round-table", cross: true, journal: true });

const storage = VamosStorage.createBrowserStorage(window);
let state = null;
let orch = null, relay = null, store = null;
const $ = (s) => document.querySelector(s);
const esc = (s) => String(s).replace(/[&<>"']/g, (c) =>
  ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
async function save() { await storage.save(state); }
function setupOrchestrator() {
  store = new VamosCore.StateOrchestrationStore(state);
  relay = new VamosCore.ManualRelayAdapter();
  const providers = new Map(TEAM.map(([id]) => [id, "manual-relay"]));
  orch = new VamosCore.DiscussionOrchestrator(store,
    new Map([["manual-relay", relay]]), providers);
}

document.querySelectorAll(".tabs button").forEach((b) => b.addEventListener("click", () => {
  document.querySelectorAll(".tabs button").forEach((x) => x.classList.toggle("active", x === b));
  document.querySelectorAll(".panel").forEach((p) =>
    p.classList.toggle("active", p.id === "tab-" + b.dataset.tab));
}));

function renderChannels() {
  $("#channels").innerHTML = CHANNELS.map((c) => {
    const pending = state.tasks.filter((t) => t.channelId === c &&
      (t.status === "pending_relay" || t.status === "dispatched")).length;
    return `<button data-channel="${esc(c)}" class="${c === state.channel ? "active" : ""}"># ${esc(c)}${pending ? ` (${pending} antre relay)` : ""}</button>`;
  }).join("");
  document.querySelectorAll("[data-channel]").forEach((b) => b.addEventListener("click", async () => {
    state.channel = b.dataset.channel; await save(); renderChannels(); renderMessages(); renderQueue();
  }));
}
function renderMessages() {
  const list = state.messages.filter((m) => m.channel === state.channel);
  $("#messages").innerHTML = list.length ? list.map((m) => `
    <article class="msg ${m.who === "Awang" ? "me" : ""}">
      <span class="who">${esc(m.who)}</span><p>${esc(m.text)}</p>
      <small>${esc(m.at)} · ${esc(m.status)}${m.to ? " · ke " + esc(m.to) : ""}</small>
    </article>`).join("")
    : `<p class="note">Belum ada pesan di channel ini.</p>`;
}
function renderQueue() {
  const open = state.tasks.filter((t) => t.channelId === state.channel &&
    (t.status === "pending_relay" || t.status === "dispatched"));
  $("#relay-queue").innerHTML = open.length ? open.map((t) => `
    <div class="card"><h3>${esc(nameOf(t.participantId))} · putaran ${t.round} · ${esc(t.kind)}</h3>
    <p>${esc(t.prompt)}</p><span class="tag gold">${esc(t.status)} · relay manual Muse</span></div>`).join("")
    : `<p class="note">Tidak ada tugas relay terbuka di channel ini.</p>`;
  $("#response-task").innerHTML = open.map((t) =>
    `<option value="${esc(t.id)}">${esc(nameOf(t.participantId))} · putaran ${t.round} · ${esc(t.status)}</option>`).join("");
}

const ACCOUNT_STATUS_LABEL = { belum_ditentukan: "belum ditentukan Awang",
  antre_broadcast: "antre broadcast GM", berjalan: "berjalan",
  menunggu_awang: "menunggu Awang", selesai: "selesai" };
function renderAccounts() {
  VamosCore.ensureAccounts(state);
  const gm = state.gm;
  const queued = state.broadcasts.filter((b) => b.status === "antre_relay_gm").length;
  $("#gm-panel").innerHTML = `
    <h2>Panel GM — Muse GM</h2>
    <p>${esc(gm.note)}</p>
    <p><span class="tag ${gm.awangOnline ? "teal" : "gold"}">${gm.awangOnline ? "Awang online" : "Awang off · GM handle semua"}</span>
    <span class="tag gold">${queued} broadcast antre relay</span>
    <span class="tag">relay manual · bukan real-time</span></p>
    <div class="row"><button type="button" id="gm-toggle">${gm.awangOnline ? "Awang off — GM handle" : "Awang kembali online"}</button></div>`;
  $("#gm-toggle").addEventListener("click", async () => {
    state.gm.awangOnline = !state.gm.awangOnline;
    state.gm.updatedAt = new Date().toISOString();
    await save(); renderAccounts();
  });
  const summary = VamosCore.accountTaskSummary(state);
  $("#accounts").innerHTML = state.accounts.map((a) => {
    const q = summary.find((x) => x.id === a.id).queuedBroadcasts;
    return `<div class="card">
      <div class="person"><div class="avatar" style="background:${esc(a.color || "#2dd4bf")}">${esc(a.label)}</div>
      <div><h3>${esc(a.name)}</h3><p>Status tugas: ${esc(ACCOUNT_STATUS_LABEL[a.status] || a.status)}</p>
      <span class="tag gold">${q} broadcast antre</span></div></div>
      <form class="compose account-form" data-account="${esc(a.id)}">
        <label>Tugas dari Awang<textarea name="task" rows="2"
          placeholder="Belum ditentukan — Awang yang menentukan tugas akun ${esc(a.label)}">${esc(a.task)}</textarea></label>
        <label>Status tugas<select name="status">
          ${Object.entries(ACCOUNT_STATUS_LABEL).map(([v, label]) =>
            `<option value="${v}"${v === a.status ? " selected" : ""}>${label}</option>`).join("")}
        </select></label>
        <button type="submit" class="primary">Simpan tugas akun ${esc(a.label)}</button>
      </form></div>`;
  }).join("");
  document.querySelectorAll(".account-form").forEach((f) =>
    f.addEventListener("submit", async (e) => {
      e.preventDefault();
      VamosCore.setAccountTask(state, f.dataset.account,
        f.elements.task.value, f.elements.status.value);
      await save(); renderAccounts();
    }));
  $("#broadcast-queue").innerHTML = state.broadcasts.length
    ? [...state.broadcasts].reverse().map((b) => `<div class="card">
        <h3>Ke ${esc(b.accountIds.map((id) => "Akun " + id.slice(-1).toUpperCase()).join(", "))}</h3>
        <p>${esc(b.message)}</p>
        <label>Status broadcast<select class="broadcast-status" data-id="${esc(b.id)}">
          ${VamosCore.BROADCAST_STATUSES.map((v) =>
            `<option value="${v}"${v === b.status ? " selected" : ""}>${v}</option>`).join("")}
        </select></label>
        <span class="tag gold">${esc(b.status)} · relay manual GM</span></div>`).join("")
    : `<p class="note">Belum ada broadcast. Awang tentukan tugas, GM broadcast dari sini.</p>`;
  document.querySelectorAll(".broadcast-status").forEach((sel) =>
    sel.addEventListener("change", async () => {
      VamosCore.setBroadcastStatus(state, sel.dataset.id, sel.value);
      await save(); renderAccounts();
    }));
}
$("#broadcast-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    const b = VamosCore.createBroadcast(state, {
      target: $("#broadcast-target").value,
      message: $("#broadcast-message").value });
    $("#broadcast-message").value = "";
    await save(); renderAccounts(); renderMessages();
    $("#broadcast-status").textContent = "Broadcast ke " + b.accountIds.length +
      " akun masuk antrean relay GM (manual, bukan terkirim otomatis).";
  } catch (err) { $("#broadcast-status").textContent = "Ditolak: " + err.message; }
});

function renderDecisions() {
  const built = state.decisions.map((d) => {
    const v = VamosCore.validateDecision(d);
    return `<div class="card"><h3>${esc(d.record.title)}</h3><p>${esc(d.record.decision)}</p>
      ${d.record.disagreements.length ? `<p>Sanggahan/perbedaan: ${esc(d.record.disagreements.join("; "))}</p>` : ""}
      <span class="tag">${esc(d.approvalStatus)} · ${v.objections.length} sanggahan · TACP</span></div>`;
  }).join("");
  $("#decisions").innerHTML = built + SEED_DECISIONS.map(([title, body, note]) => `
    <div class="card"><h3>${esc(title)}</h3><p>${esc(body)}</p><p>${esc(note)}</p>
    <span class="tag">catatan TACP · persetujuan akhir Awang</span></div>`).join("");
  $("#evidence-list").innerHTML = state.evidence.length ? state.evidence.map((e) =>
    `<p class="note">[${esc(e.type)}] ${esc(nameOf(e.participantId))}: ${esc(e.statement)}</p>`).join("")
    : `<p class="note">Belum ada evidence tersimpan.</p>`;
}

$("#compose").addEventListener("submit", async (e) => {
  e.preventDefault();
  const text = $("#draft").value.trim(); if (!text) return;
  const recipient = $("#recipient").value;
  const participantIds = recipient === "semua" ? ["chatgpt", "gemini"] : [recipient];
  state.messages.push({ channel: state.channel, who: "Awang",
    to: participantIds.map(nameOf).join(", "), text,
    at: new Date().toLocaleString("id-ID"), status: "instruksi tersimpan" });
  const run = await orch.createRun({ channelId: state.channel, topic: text.slice(0, 80),
    participantIds, prompt: text });
  await orch.dispatchPending(run.id); // masuk antrean relay manual, bukan API
  $("#draft").value = ""; await save();
  renderChannels(); renderMessages(); renderQueue();
});
$("#response-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const taskId = $("#response-task").value, body = $("#response-body").value.trim();
  const task = state.tasks.find((t) => t.id === taskId);
  if (!task || !body) { $("#response-status").textContent = "Pilih tugas dan isi balasan dulu."; return; }
  try {
    const response = { taskId, participantId: task.participantId, body,
      kind: task.kind, receivedAt: new Date().toISOString() };
    relay.submitResponse(response);
    const received = await orch.receiveResponse(response);
    VamosCore.saveResponseMessage(state, received, response, nameOf(task.participantId));
    await orch.dispatchPending(task.runId); // putaran kritik silang bila terbentuk
    $("#response-body").value = ""; await save();
    $("#response-status").textContent = "Balasan tervalidasi dan tersimpan sebagai pesan.";
    renderChannels(); renderMessages(); renderQueue();
  } catch (err) { $("#response-status").textContent = "Ditolak: " + err.message; }
});
$("#evidence-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    VamosCore.addEvidence(state, VamosCore.createEvidence({
      participantId: $("#evidence-who").value, type: $("#evidence-type").value,
      statement: $("#evidence-text").value, source: "frontend manual" }));
    $("#evidence-text").value = ""; await save(); renderDecisions();
  } catch (err) { $("#decision-status").textContent = "Ditolak: " + err.message; }
});
$("#decision-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    const draft = VamosCore.buildDecision({
      id: VamosCore.nextId("dec"), channelId: state.channel,
      title: $("#decision-title").value.trim(), decision: $("#decision-body").value.trim(),
      rationale: $("#decision-rationale").value.trim(),
      testPlan: $("#decision-test").value.trim(), decidedBy: "awang",
      successMetrics: $("#decision-metrics").value.split(",").map((x) => x.trim()).filter(Boolean),
    }, state.evidence);
    const v = VamosCore.saveDecision(state, draft);
    await save(); renderDecisions();
    $("#decision-status").textContent = "Keputusan tersimpan (pending_human, " +
      v.objections.length + " sanggahan ditampilkan).";
  } catch (err) { $("#decision-status").textContent = "Ditolak: " + err.message; }
});

$("#team").innerHTML = TEAM.map(([, name, role, status, color]) => `
  <div class="card person"><div class="avatar" style="background:${color}">${esc(name[0])}</div>
  <div><h3>${esc(name)}</h3><p>${esc(role)}</p><span class="tag teal">${esc(status)}</span></div></div>`).join("");
$("#projects").innerHTML = PROJECTS.map(([name, desc]) => `
  <div class="card"><h3>${esc(name)}</h3><p>${esc(desc)}</p>
  <span class="tag gold">status manual · 13 Des 2026</span></div>`).join("");

function fillNetwork() {
  const net = state.network || defaultNetwork();
  $("#net-region").value = net.region; $("#net-protocol").value = net.protocol;
  $("#net-profile").value = net.profile || ""; $("#net-proxy-type").value = net.proxyType;
  $("#net-proxy-host").value = net.proxyHost || ""; $("#net-proxy-port").value = net.proxyPort || "";
  $("#room-mode").value = net.mode; $("#room-cross").checked = !!net.cross;
  $("#room-journal").checked = !!net.journal;
}
$("#network-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  state.network = { region: $("#net-region").value, protocol: $("#net-protocol").value,
    profile: $("#net-profile").value.trim(), proxyType: $("#net-proxy-type").value,
    proxyHost: $("#net-proxy-host").value.trim(), proxyPort: $("#net-proxy-port").value,
    mode: $("#room-mode").value, cross: $("#room-cross").checked, journal: $("#room-journal").checked };
  await save(); $("#network-saved").textContent = "Pengaturan tersimpan lokal. Tunnel tetap belum terverifikasi.";
});
$("#export-btn").addEventListener("click", async () => {
  const blob = new Blob([await storage.exportJSON()], { type: "application/json" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob); a.download = "vamos-agent-export.json"; a.click();
  URL.revokeObjectURL(a.href);
  $("#data-status").textContent = "Ekspor JSON dibuat.";
});
$("#import-file").addEventListener("change", async (e) => {
  const file = e.target.files[0]; if (!file) return;
  try {
    state = await storage.importJSON(await file.text()); // validasi sebelum menimpa
    VamosCore.ensureAccounts(state);
    setupOrchestrator();
    $("#data-status").textContent = "Impor tervalidasi dan tersimpan.";
    renderAccounts(); renderChannels(); renderMessages(); renderQueue(); renderDecisions(); fillNetwork();
  } catch (err) {
    $("#data-status").textContent = "Impor gagal, data lama utuh: " + err.message;
  }
});
$("#reset-btn").addEventListener("click", async () => {
  state = VamosStorage.emptyState();
  state.messages = seedMessages(); state.network = defaultNetwork();
  VamosCore.ensureAccounts(state);
  setupOrchestrator(); await save();
  renderAccounts(); renderChannels(); renderMessages(); renderQueue(); renderDecisions(); fillNetwork();
  $("#data-status").textContent = "Data lokal direset ke contoh awal.";
});

(async function init() {
  const migration = await VamosStorage.migrateFromLocalStorage(storage, window.localStorage);
  state = migration.state || await storage.load();
  if (!state) {
    state = VamosStorage.emptyState();
    state.messages = seedMessages(); state.network = defaultNetwork();
    await save();
  }
  if (!state.network) state.network = defaultNetwork();
  VamosCore.ensureAccounts(state);
  setupOrchestrator();
  $("#storage-status").textContent = "Penyimpanan: " + storage.kind +
    " · skema v" + VamosStorage.SCHEMA_VERSION +
    (migration.migrated ? " · migrasi localStorage v1 terverifikasi (backup lama dipertahankan)" : "");
  renderAccounts(); renderChannels(); renderMessages(); renderQueue(); renderDecisions(); fillNetwork();
})();
