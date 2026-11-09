import { useEffect, useState } from "react";
import { api } from "./api";
import { OpenRouterModels } from "./OpenRouterModels";

export function ContextPlanner({ project, revision, onJob }: { project: string; revision: string; onJob: (id: string) => Promise<void> }) {
  const [snapshot, setSnapshot] = useState<string | null>(null);
  const [providers, setProviders] = useState<{name: string; available: boolean; live: boolean}[]>([]);
  const [provider, setProvider] = useState("fixture");
  const [model,setModel]=useState("");
  const [workflow, setWorkflow] = useState("library-cycle");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const refresh = async () => {
    const [state, list] = await Promise.all([api<{active_snapshot_id: string | null}>(`/projects/${project}/context-state`), api<{name: string; available: boolean; live: boolean}[]>("/providers")]);
    setSnapshot(state.active_snapshot_id); setProviders(list);
  };
  useEffect(() => { void refresh().catch(e => setError(String(e))); }, [project, revision]);
  return <div>
    <h3>Plan from reviewed context</h3>
    <p>{snapshot ? `Active context: ${snapshot}` : "Approve the latest imported context before planning."}</p>
    <p className="hint">Fixture mode returns the library example after checking its reviewed requirements and dependencies. Live providers send retrieved context and reusable feedback to the selected model. OpenRouter offers per-job model selection within the configured price limits. Every result is a draft that requires review and approval.</p>
    <div className="controls">
      <label>Planning provider<select value={provider} onChange={e => setProvider(e.target.value)}>{providers.map(value => <option key={value.name} value={value.name} disabled={!value.available}>{value.name === "fixture" ? "Fixture · no AI call" : value.name === "gemini" ? "Gemini · live API" : value.name === "openrouter" ? "OpenRouter · choose model" : "OpenAI · live API"}{!value.available && " · not configured"}</option>)}</select></label>
      <label>Planning workflow<select value={workflow} onChange={e => setWorkflow(e.target.value)}><option value="library-cycle">Import, borrow and return</option><option value="vendor-timeout">Catalog timeout</option></select></label>
      <button disabled={busy || !snapshot || (provider === "openrouter" && !model)} onClick={async () => {
        setBusy(true); setError("");
        try {
          const result = await api<{jobId: string}>(`/projects/${project}/plans`, {snapshotId: snapshot, workflow, provider, model: provider === "openrouter" ? model : undefined});
          await onJob(result.jobId); await refresh();
        } catch (e) { setError(e instanceof Error ? e.message : "Planning failed"); }
        finally { setBusy(false); }
      }}>{busy ? "Planning…" : "Plan scenario from graph"}</button>
    </div>
    {provider === "openrouter" && <OpenRouterModels value={model} onChange={setModel} disabled={busy} />}
    {error && <p role="alert" className="error">{error}</p>}
  </div>;
}
