import { useState } from "react";
import { api } from "./api";
import { ContextPlanner } from "./ContextPlanner";
import { OpenRouterModels } from "./OpenRouterModels";

export function GraphReview({ project, snapshot, onJob }: { project: string; snapshot: string; onJob: (id: string) => Promise<void> }) {
  const [review, setReview] = useState<string | null>(null);
  const [coverageNotes, setCoverageNotes] = useState<string[]>([]);
  const [reviewOpen, setReviewOpen] = useState(false);
  const [active, setActive] = useState("");
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [graph, setGraph] = useState<unknown>(null);
  const [acknowledged, setAcknowledged] = useState(false);
  const [provider,setProvider]=useState("gemini");
  const [model,setModel]=useState("");
  const base = `/projects/${project}/snapshots/${snapshot}`;
  const action = async (work: () => Promise<void>) => {
    setBusy(true); setError(""); setMessage("");
    try { await work(); } catch (e) { setError(e instanceof Error ? e.message : "Review failed"); }
    finally { setBusy(false); }
  };
  const load = (fixture: boolean) => action(async () => {
    const result = await api<{ review: unknown; jobId?: string; currentSource?: boolean }>(`${base}/${fixture ? "extract-fixture" : "review"}`, fixture ? {} : undefined);
    setReview(JSON.stringify(result.review, null, 2)); setReviewOpen(true); setAcknowledged(false);
    setCoverageNotes([]);
    if (result.jobId) await onJob(result.jobId);
    setMessage(fixture ? "Fixture candidates loaded from the unchanged library rules. No AI call was made. Check each fact and its source before approval." : result.currentSource ? "Review the parsed endpoints and add source-backed facts below." : "This source snapshot is stale. Select the latest import to approve context.");
  });
  const approve = () => action(async () => {
    if (review === null) return;
    const result = await api<{ jobId: string; snapshotId: string; importStatus: string }>(`${base}/reviews`, JSON.parse(review));
    setActive(result.snapshotId); setReview(null); setReviewOpen(false); setAcknowledged(false);
    await onJob(result.jobId);
    if (result.importStatus !== "READY") { setMessage("Review saved; graph projection failed. Retry this review after restoring Neo4j."); return; }
    setGraph(await api(`/projects/${project}/snapshots/${result.snapshotId}/graph`));
    setMessage("Approved a new immutable context snapshot. New scenarios can use its reviewed Neo4j facts.");
  });
  return <div className="graph-review">
    <h3>Review requirements and dependencies</h3>
    <p>Review includes the parsed endpoints. Add rules, values and relationships with document IDs and line ranges. Approval creates a new snapshot; source documents stay unchanged.</p>
    <div className="controls">
      <button className="secondary" disabled={busy} aria-expanded={reviewOpen} aria-controls="graph-review-editor" onClick={() => {
        if (review === null) void load(false);
        else setReviewOpen(open => !open);
      }}>{reviewOpen ? "Hide graph review" : review === null ? "Start manual graph review" : "Show graph review"}</button>
      <button className="secondary" disabled={busy} onClick={() => load(true)}>Load library fixture candidates</button>
      <label>Extraction provider<select value={provider} disabled={busy} onChange={e=>setProvider(e.target.value)}><option value="gemini">Gemini</option><option value="openrouter">OpenRouter</option></select></label>
      <button className="secondary" disabled={busy || (provider === "openrouter" && !model)} onClick={() => action(async () => {
        const result = await api<{review?: unknown; jobId: string; status?: string; coverageNotes?: string[]}>(`${base}/extract`, {provider, model: provider === "openrouter" ? model : undefined});
        await onJob(result.jobId);
        if (!result.review) { setError("Extraction failed. Open the job for the saved output and error."); return; }
        setCoverageNotes(result.coverageNotes ?? []);
        setReview(JSON.stringify(result.review, null, 2)); setReviewOpen(true); setAcknowledged(false);
        setMessage(result.status === "ERROR" ? "The model output needs correction. Its original response and validation error are saved. Resolve the listed problems and check every source before approval." : "Model candidates are ready for review. Check each source, normalized claim and conflict before approval.");
      })}>Extract candidates</button>
    </div>
    {provider === "openrouter" && <OpenRouterModels value={model} onChange={setModel} disabled={busy} />}
    {message && <p role="status" className="notice">{message}</p>}
    {error && <p role="alert" className="error">{error}</p>}
    <div id="graph-review-editor" hidden={!reviewOpen}>
      {coverageNotes.length > 0 && <div>
        <h4>Check the original extraction for missing facts</h4>
        <ul>{coverageNotes.map(note => <li key={note}>{note}</li>)}</ul>
      </div>}
      <label>Graph review JSON<textarea className="json-editor" spellCheck={false} rows={20} value={review ?? ""} onChange={e => { setReview(e.target.value); setAcknowledged(false); }} /></label>
      <p className="hint">Each added node needs id, kind, statement, documentId, lineStart and lineEnd. Relationships use type, from and to instead of kind. Business rules may include a claim with subject, predicate, condition and value. Conflicting claims and ambiguous producers block approval even if the conflicts list is cleared. Resolve the facts and explain the source decision in the statements.</p>
      <label className="checkbox"><input type="checkbox" checked={acknowledged} onChange={e => setAcknowledged(e.target.checked)} />I reviewed the endpoints, facts and cited source lines.</label>
      <button disabled={busy || !review?.trim() || !acknowledged} onClick={approve}>Approve graph snapshot</button>
    </div>
    {active && <>
      <p className="mono">Reviewed snapshot: {active}</p>
      <button className="secondary" disabled={busy} onClick={() => action(async () => {
        const result = await api<{jobId: string; importStatus: string}>(`/projects/${project}/reviews/${active}/retry`, {});
        await onJob(result.jobId);
        if (result.importStatus === "READY") setGraph(await api(`/projects/${project}/snapshots/${active}/graph`));
        setMessage(`Review projection: ${result.importStatus}`);
      })}>Retry reviewed graph projection</button>
    </>}
    {graph !== null && <details><summary>Approved graph and source evidence</summary><pre>{JSON.stringify(graph, null, 2)}</pre></details>}
    <ContextPlanner project={project} revision={active} onJob={onJob} />
  </div>;
}
