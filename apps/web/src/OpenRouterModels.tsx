import { useState } from "react";
import { api } from "./api";

type Model = {id: string; name: string; contextLength: number; inputPerMillion: number; outputPerMillion: number};
type Catalog = {models: Model[]; inputCapPerMillion: number; outputCapPerMillion: number; freeOnly: boolean};
export function OpenRouterModels({value,onChange,disabled,freeOnly}: {freeOnly?: boolean; value: string; onChange: (value: string) => void; disabled: boolean}) {
  const [catalog,setCatalog]=useState<Catalog | null>(null);
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState("");
  return <div>
    <button className="secondary" disabled={busy || disabled} onClick={async()=>{
      setBusy(true); setError("");
      try {
        const next = await api<Catalog>("/providers/openrouter/models");
        if (freeOnly) {
          next.freeOnly = true;
          next.models = next.models.filter(m => m.inputPerMillion === 0 && m.outputPerMillion === 0);
        }
        setCatalog(next);
        if (!next.models.some(item => item.id === value)) onChange("");
      }
      catch(e) {setError(e instanceof Error?e.message:"Model list unavailable");} finally {setBusy(false);}
    }}>{busy?"Loading models…":"Load models within budget"}</button>
    {catalog && <>
      <p className="hint">{catalog.freeOnly?"Free models only.":`Price limits: $${catalog.inputCapPerMillion} input / $${catalog.outputCapPerMillion} output per million tokens.`} Only models advertising text output, JSON support and at least 16k context are listed. Availability and quality vary; no automatic model switch.</p>
      <label>OpenRouter model<select value={value} disabled={disabled} onChange={e=>onChange(e.target.value)}>
        <option value="">Choose a model</option>
        {catalog.models.map(model=><option key={model.id} value={model.id}>{model.name} · ${model.inputPerMillion} in / ${model.outputPerMillion} out per M · {model.contextLength} context</option>)}
      </select></label>
      {!catalog.models.length && <p>No models meet the configured limits. Change the local budget settings or try again later.</p>}
    </>}
    {error && <p role="alert" className="error">{error}</p>}
  </div>;
}
