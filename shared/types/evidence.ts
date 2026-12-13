/**
 * Evidence: potongan bukti/pendapat peserta untuk Decision Engine (P2).
 * Deterministik, tanpa memanggil AI. Zero-Cost First: tidak ada API berbayar.
 */
export type EvidenceType = "support" | "objection" | "assumption" | "risk" | "unknown";
export interface Evidence {
  id: string;
  decisionId: string;
  participantId: string;
  type: EvidenceType;
  statement: string;
  /** Sumber pernyataan, mis. "ChatGPT analisis independen 2026-12-13". */
  source: string;
  createdAt: string; // ISO 8601
}
