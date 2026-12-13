"use strict";
/* Vamos Agent — frontend statis mandiri (P3).
   Data lokal browser (localStorage). Relay manual oleh Muse lewat browser,
   bukan API dan bukan real-time. Tunnel VPN/proxy belum aktif/terverifikasi. */
const KEY = "vamos-agent-v1";
const CHANNELS = ["Strategi Umum", "Produk Digital", "Sekejap Fakta", "Clipper",
  "AnimasiKita", "Game Warung", "Vamos Agent"];
const TEAM = [
  ["Awang", "CEO / product owner", "keputusan akhir", "#d4af5f"],
  ["Muse", "GM / orchestrator / QC", "relay manual", "#2dd4bf"],
  ["ChatGPT", "Sparring strategi & arsitektur", "relay manual", "#7dd3fc"],
  ["Gemini", "Sparring riset & kritik", "relay manual", "#c4b5fd"],
  ["Muse · Sekejap Fakta", "Project agent", "terdaftar", "#fca5a5"],
  ["Muse · Produk Digital", "Project agent", "terdaftar", "#fcd34d"],
  ["Muse · Blox Rush", "Project agent", "terdaftar", "#86efac"],
  ["Muse · ClipKatha", "Project agent", "terdaftar", "#f9a8d4"],
  ["Muse · Nada Momen", "Project agent", "terdaftar", "#93c5fd"],
  ["Muse · AnimasiKita", "Project agent", "terdaftar", "#fdba74"]
];
const PROJECTS = [
  ["Sekejap Fakta", "Slot 12.00 & 19.00 WIB, uji 2 video/hari menuju monetisasi."],
  ["Produk Digital", "Eksperimen hero 72 Prompt AI Foto; funnel Lynk 68 → 18 → Rp0."],
  ["Blox Rush", "Earned $2.00 (belum payout); campaign RoAutomation s.d. awal Jan 2027."],
  ["ClipKatha", "Tarun menuju ambang 2.500 views sebelum 16 Des."],
  ["Nada Momen", "Uji kepercayaan: gerbang ≥40% stayed + 500 views per klip QC."],
  ["AnimasiKita", "Film penuh + Shorts teaser sebagai umpan; komentar dibalas nightly."]
];
const DECISIONS = [
  ["Validasi kanal trafik dulu", "100–200 klik relevan ke Lynk sebelum optimasi konversi.",
   "ChatGPT awalnya fokus konversi; Gemini mengkritik trafik nol. Muse memutuskan gabungan keduanya."],
  ["Hero: 72 Prompt AI Foto", "Satu produk hero 7 hari (13–19 Des), promosi banyak produk dihentikan.",
   "Dipilih dari bukti klik kategori AI dan kemudahan demo before-after."],
  ["Vamos Agent Zero-Cost First", "Web dulu, tanpa modal: tanpa API/server/VPN berbayar; APK menyusul.",
   "Perintah Awang 13 Des 2026; ChatGPT menyusun P0–P3, Muse mengeksekusi."]
];
const seed = () => ({
  channel: "Vamos Agent",
  messages: [
    { channel: "Vamos Agent", who: "Muse", text: "Vamos Agent dibangun web dulu, repo GitHub trihandono026-glitch/Vamos-Agent. Panel VPN/proxy konfigurasi saja, tunnel belum terverifikasi.", at: "13 Des 2026", status: "catatan" },
    { channel: "Vamos Agent", who: "ChatGPT", text: "Revisi: fondasi dulu (P0), orkestrator (P1), decision engine (P2), lepas dari runtime (P3). Sepuluh kartu bukan berarti sepuluh AI bekerja.", at: "13 Des 2026", status: "relay manual" },
    { channel: "Strategi Umum", who: "Gemini", text: "Optimasi konversi di trafik nol itu sia-sia; validasi satu kanal trafik dulu.", at: "12 Des 2026", status: "relay manual" }
  ],
  network: { region: "Indonesia", protocol: "WireGuard", profile: "", proxyType: "HTTP",
    proxyHost: "", proxyPort: "", mode: "Round-table", cross: true, journal: true }
});
let state;
try { state = JSON.parse(localStorage.getItem(KEY)) || seed(); }
catch (e) { state = seed(); }
const save = () => localStorage.setItem(KEY, JSON.stringify(state));
const $ = (s) => document.querySelector(s);
const esc = (s) => String(s).replace(/[&<>"']/g, (c) =>
  ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

document.querySelectorAll(".tabs button").forEach((b) => b.addEventListener("click", () => {
  document.querySelectorAll(".tabs button").forEach((x) => x.classList.toggle("active", x === b));
  document.querySelectorAll(".panel").forEach((p) =>
    p.classList.toggle("active", p.id === "tab-" + b.dataset.tab));
}));

function renderChannels() {
  $("#channels").innerHTML = CHANNELS.map((c) => {
    const pending = state.messages.filter((m) => m.channel === c && m.status === "menunggu diteruskan").length;
    return `<button data-channel="${esc(c)}" class="${c === state.channel ? "active" : ""}"># ${esc(c)}${pending ? ` (${pending} menunggu)` : ""}</button>`;
  }).join("");
  document.querySelectorAll("[data-channel]").forEach((b) => b.addEventListener("click", () => {
    state.channel = b.dataset.channel; save(); renderChannels(); renderMessages();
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
$("#compose").addEventListener("submit", (e) => {
  e.preventDefault();
  const text = $("#draft").value.trim(); if (!text) return;
  state.messages.push({ channel: state.channel, who: "Awang", to: $("#recipient").value,
    text, at: new Date().toLocaleString("id-ID"), status: "menunggu diteruskan" });
  $("#draft").value = ""; save(); renderChannels(); renderMessages();
});

$("#team").innerHTML = TEAM.map(([name, role, status, color]) => `
  <div class="card person"><div class="avatar" style="background:${color}">${esc(name[0])}</div>
  <div><h3>${esc(name)}</h3><p>${esc(role)}</p><span class="tag teal">${esc(status)}</span></div></div>`).join("");
$("#projects").innerHTML = PROJECTS.map(([name, desc]) => `
  <div class="card"><h3>${esc(name)}</h3><p>${esc(desc)}</p>
  <span class="tag gold">status manual · 13 Des 2026</span></div>`).join("");
$("#decisions").innerHTML = DECISIONS.map(([title, body, note]) => `
  <div class="card"><h3>${esc(title)}</h3><p>${esc(body)}</p><p>${esc(note)}</p>
  <span class="tag">TACP · persetujuan akhir Awang</span></div>`).join("");

const net = state.network || seed().network;
$("#net-region").value = net.region; $("#net-protocol").value = net.protocol;
$("#net-profile").value = net.profile || ""; $("#net-proxy-type").value = net.proxyType;
$("#net-proxy-host").value = net.proxyHost || ""; $("#net-proxy-port").value = net.proxyPort || "";
$("#room-mode").value = net.mode; $("#room-cross").checked = !!net.cross;
$("#room-journal").checked = !!net.journal;
$("#network-form").addEventListener("submit", (e) => {
  e.preventDefault();
  state.network = { region: $("#net-region").value, protocol: $("#net-protocol").value,
    profile: $("#net-profile").value.trim(), proxyType: $("#net-proxy-type").value,
    proxyHost: $("#net-proxy-host").value.trim(), proxyPort: $("#net-proxy-port").value,
    mode: $("#room-mode").value, cross: $("#room-cross").checked, journal: $("#room-journal").checked };
  save(); $("#network-saved").textContent = "Pengaturan tersimpan lokal. Tunnel tetap belum terverifikasi.";
});

$("#export-btn").addEventListener("click", () => {
  const blob = new Blob([JSON.stringify(state, null, 2)], { type: "application/json" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob); a.download = "vamos-agent-export.json"; a.click();
  URL.revokeObjectURL(a.href);
  $("#data-status").textContent = "Ekspor JSON dibuat.";
});
$("#import-file").addEventListener("change", async (e) => {
  const file = e.target.files[0]; if (!file) return;
  try {
    const data = JSON.parse(await file.text());
    if (!data || !Array.isArray(data.messages)) throw new Error("format tidak dikenal");
    state = Object.assign(seed(), data); save();
    $("#data-status").textContent = "Impor berhasil. Muat ulang halaman untuk melihat semuanya.";
    renderChannels(); renderMessages();
  } catch (err) { $("#data-status").textContent = "Impor gagal: " + err.message; }
});
$("#reset-btn").addEventListener("click", () => {
  state = seed(); save(); renderChannels(); renderMessages();
  $("#data-status").textContent = "Data lokal direset ke contoh awal.";
});

renderChannels(); renderMessages();
