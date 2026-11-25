import { useEffect, useState } from "react";
import { api } from "./api";
import { OpenRouterModels } from "./OpenRouterModels";

export function ContextPlanner({ project, revision, uploadedOnly = false, onJob }: { project: string; revision: string; uploadedOnly?: boolean; onJob: (id: string) => Promise<void> }) {
  const [snapshot, setSnapshot] = useState<string | null>(null);
  const [providers, setProviders] = useState<{name: string; available: boolean; live: boolean}[]>([]);
  const [provider, setProvider] = useState("gemini");
  const [model,setModel]=useState("");
  const [workflow, setWorkflow] = useState("api-contract");
  const [objective, setObjective] = useState("");
  const [operations, setOperations] = useState("");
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
    <p className="hint">Describe the behavior to test. Planning uses the uploaded API schemas and reviewed requirements and architecture from Neo4j. Review the draft before generating its Maven project. The exported project uses your target URL and credentials.</p>
    {workflow === "api-contract" && <>
      <label>Test objective<textarea maxLength={2000} value={objective} onChange={e => setObjective(e.target.value)} placeholder="Describe the workflow, expected behavior and failure cases to test" /></label>
      <label>Operation IDs to include (optional)<input value={operations} onChange={e => setOperations(e.target.value)} placeholder="Comma-separated IDs; leave blank to include the approved API" /></label>
    </>}
    <div className="controls">
      <label>Planning provider<select value={provider} onChange={e => setProvider(e.target.value)}>{providers.map(value => <option key={value.name} value={value.name} disabled={!value.available || (value.name === "fixture" && workflow === "api-contract")}>{value.name === "fixture" ? "Fixture · no AI call" : value.name === "gemini" ? "Gemini · live API" : value.name === "openrouter" ? "OpenRouter · choose model" : "OpenAI · live API"}{!value.available && " · not configured"}</option>)}</select></label>
      {!uploadedOnly && <label>Planning workflow<select value={workflow} onChange={e => setWorkflow(e.target.value)}><option value="api-contract">Uploaded API</option><option value="library-cycle">Import, borrow and return</option><option value="vendor-timeout">Catalog timeout</option></select></label>}
      <button disabled={busy || !snapshot || !providers.some(p => p.name === provider && p.available) || (provider === "openrouter" && !model) || (workflow === "api-contract" && (!objective.trim() || provider === "fixture"))} onClick={async () => {
        setBusy(true); setError("");
        try {
          const result = await api<{jobId: string}>(`/projects/${project}/plans`, {snapshotId: snapshot, workflow, provider, objective: workflow === "api-contract" ? objective : workflow, operations: workflow === "api-contract" ? operations.split(",").map(value => value.trim()).filter(Boolean) : [], model: provider === "openrouter" ? model : undefined});
          await onJob(result.jobId); await refresh();
        } catch (e) { setError(e instanceof Error ? e.message : "Planning failed"); }
        finally { setBusy(false); }
      }}>{busy ? "Planning…" : "Plan scenario from graph"}</button>
    </div>
    {provider === "openrouter" && <OpenRouterModels value={model} onChange={setModel} disabled={busy} />}
    {error && <p role="alert" className="error">{error}</p>}
  </div>;
}
