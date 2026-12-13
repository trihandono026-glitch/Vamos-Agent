/**
 * Kontrak data inti Vamos Agent.
 * Usulan ChatGPT (revisi P0, 13 Desember 2026), ditulis Muse.
 *
 * Catatan jujur: kontrak ini fondasi. UI web saat ini berjalan di runtime
 * Muse (Space muse-ai-war-room) dan data tersimpan di runtime Muse;
 * relay ChatGPT/Gemini via browser oleh Muse, bukan API.
 */

export type ParticipantStatus =
  | "online" // peserta siap menerima giliran
  | "busy" // sedang memproses
  | "offline" // tidak terhubung
  | "relay_pending" // menunggu diteruskan Muse via browser
  | "error"; // koneksi/adapter gagal; tidak boleh pura-pura menjawab

export type ParticipantRole =
  | "ceo"
  | "gm"
  | "strategy"
  | "research_critic"
  | "project_agent";

export interface Participant {
  id: string;
  displayName: string;
  role: ParticipantRole;
  /** Provider di belakang peserta, mis. "muse" | "chatgpt" | "gemini" | "human". */
  provider: string;
  status: ParticipantStatus;
  /** Channel yang diikuti peserta. */
  channelIds: string[];
  /** Catatan status terakhir, mis. alasan offline/error. */
  statusNote?: string;
  updatedAt: string; // ISO 8601
}

export interface Channel {
  id: string;
  name: string;
  topic: string;
  participantIds: string[];
  createdAt: string; // ISO 8601
}

export type MessageKind =
  | "analysis"
  | "critique"
  | "second_opinion"
  | "synthesis"
  | "decision"
  | "note"
  | "question";

export type MessageDeliveryStatus =
  | "delivered"
  | "pending_relay" // tersimpan, menunggu diteruskan Muse
  | "failed";

export interface Message {
  id: string;
  channelId: string;
  senderId: string; // Participant.id
  /** Tujuan khusus bila pesan diarahkan ke peserta tertentu. */
  recipientId?: string;
  kind: MessageKind;
  body: string;
  deliveryStatus: MessageDeliveryStatus;
  createdAt: string; // ISO 8601
}

export interface DecisionPosition {
  participantId: string;
  position: string;
}

export interface DecisionRecord {
  id: string;
  channelId: string;
  title: string;
  /** Posisi tiap peserta sebelum keputusan akhir (TACP). */
  positions: DecisionPosition[];
  /** Perbedaan pendapat tidak disembunyikan. */
  disagreements: string[];
  decision: string;
  rationale: string; // alasan
  assumptions: string[]; // asumsi
  risks: string[]; // risiko
  successMetrics: string[]; // metrik keberhasilan
  testPlan: string; // cara pengujian
  decidedBy: string; // Participant.id pengambil keputusan akhir
  createdAt: string; // ISO 8601
}
