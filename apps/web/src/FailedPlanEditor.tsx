import { useState } from "react";
import { api } from "./api";

export function FailedPlanEditor({ jobId, artifactId, onJob }: { jobId: string; artifactId: string; onJob: (id: string) => Promise<void> }) {
  const [body, setBody] = useState("");
  const [notes, setNotes] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const act = async (work: () => Promise<void>) => {
    setBusy(true); setError("");
    try { await work(); } catch (e) { setError(e instanceof Error ? e.message : "Review failed"); }
    finally { setBusy(false); }
  };
  return <details>
    <summary>Review rejected model output</summary>
    <p>The original response and failed job stay unchanged. Corrections create a separate draft with your notes; approval is still required before running.</p>
    <button className="secondary" disabled={busy} onClick={() => act(async () => setBody(JSON.stringify(await api(`/artifacts/${artifactId}`), null, 2)))}>Load original response</button>
    {body && <>
      <label>Corrected scenario JSON<textarea className="json-editor" rows={20} spellCheck={false} value={body} onChange={e => setBody(e.target.value)} /></label>
      <label>What you corrected<textarea maxLength={4000} value={notes} onChange={e => setNotes(e.target.value)} /></label>
      <button disabled={busy || !notes.trim()} onClick={() => act(async () => {
        const result = await api<{jobId: string}>(`/jobs/${jobId}/review-output`, {body: JSON.parse(body), reviewer: "local-user", notes});
        await onJob(result.jobId);
      })}>Save corrected draft</button>
    </>}
    {error && <p role="alert" className="error">{error}</p>}
  </details>;
}
