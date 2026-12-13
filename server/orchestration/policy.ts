/**
 * Kebijakan orkestrasi diskusi (P1): batas agar AI tidak saling membalas
 * tanpa akhir. Spesifikasi ChatGPT, ditulis Muse, 13 Desember 2026.
 */

export interface OrchestrationPolicy {
  /** Putaran kritik silang setelah analisis independen. Default 1. */
  crossCritiqueRounds: number;
  /** Maks peserta dalam satu run. */
  maxParticipants: number;
  /** Maks respons total per run (semua putaran). */
  maxResponsesPerRun: number;
  /** Timeout menunggu respons satu peserta (ms). */
  responseTimeoutMs: number;
  /** Maks percobaan dispatch ulang per tugas. */
  maxAttempts: number;
}

export const DEFAULT_POLICY: OrchestrationPolicy = {
  crossCritiqueRounds: 1,
  maxParticipants: 10,
  maxResponsesPerRun: 30,
  responseTimeoutMs: 10 * 60 * 1000,
  maxAttempts: 3,
};

export function validatePolicy(policy: OrchestrationPolicy): string[] {
  const errors: string[] = [];
  if (policy.crossCritiqueRounds < 0 || policy.crossCritiqueRounds > 3)
    errors.push("crossCritiqueRounds harus 0-3");
  if (policy.maxParticipants < 1 || policy.maxParticipants > 20)
    errors.push("maxParticipants harus 1-20");
  if (policy.maxResponsesPerRun < 1)
    errors.push("maxResponsesPerRun minimal 1");
  if (policy.responseTimeoutMs < 1000)
    errors.push("responseTimeoutMs minimal 1000");
  if (policy.maxAttempts < 1 || policy.maxAttempts > 5)
    errors.push("maxAttempts harus 1-5");
  return errors;
}
