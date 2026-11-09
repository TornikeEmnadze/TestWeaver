import { useState } from "react";

export function ScenarioEditor({ body, busy, onSave }: { body: unknown; busy: boolean; onSave: (body: unknown) => Promise<void> }) {
  const [value, setValue] = useState(JSON.stringify(body, null, 2));
  const [error, setError] = useState("");
  return <details>
    <summary>Edit scenario as a new version</summary>
    <p>Saving creates a new draft and supersedes this version. The new version requires approval before generation or execution. Project, context and environment changes require a new plan.</p>
    <label>Scenario JSON<textarea className="json-editor" spellCheck={false} rows={22} value={value} onChange={e => setValue(e.target.value)} /></label>
    {error && <p role="alert" className="error">{error}</p>}
    <button disabled={busy} onClick={async () => {
      setError("");
      try { await onSave(JSON.parse(value)); } catch (e) { setError(e instanceof Error ? e.message : "Invalid scenario"); }
    }}>Save new draft version</button>
  </details>;
}
