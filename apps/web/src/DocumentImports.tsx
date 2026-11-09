import { useEffect, useState } from "react";
import { api } from "./api";
import { GraphReview } from "./GraphReview";

type Source = { id: string; name: string; kind: string; sha256: string };
type Import = {
  project_id: string;
  snapshot_id: string;
  job_id: string;
  import_status: string;
  documents: Source[];
  warnings: string[];
};
type Fact = {
  id: string;
  kind?: string;
  name?: string;
  method?: string;
  path?: string;
  reviewStatus: string;
  documentId?: string;
  sourceLocation?: string;
  sourceSha256?: string;
  from?: string;
  to?: string;
  type?: string;
};
type Graph = { storage: string; nodes: Fact[]; edges: Fact[] };
type Result = { jobId: string; snapshotId: string; importStatus: string; message?: string };

export function DocumentImports({ onJob }: { onJob: (id: string) => Promise<void> }) {
  const [project, setProject] = useState("library-docs");
  const [files, setFiles] = useState<File[]>([]);
  const [imports, setImports] = useState<Import[]>([]);
  const [selected, setSelected] = useState<Import | null>(null);
  const [graph, setGraph] = useState<Graph | null>(null);
  const [source, setSource] = useState<{ name: string; body: string; hash: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const refresh = async () => {
    const rows = await api<Import[]>("/imports");
    setImports(rows);
    return rows;
  };
  useEffect(() => { void refresh().catch(e => setError(String(e))); }, []);
  const action = async (work: () => Promise<void>) => {
    setBusy(true); setError(""); setNotice("");
    try { await work(); } catch (e) { setError(e instanceof Error ? e.message : "Import failed"); }
    finally { setBusy(false); }
  };
  const inspect = async (value: Import) => {
    setSelected(value); setGraph(null); setSource(null);
    if (value.import_status === "READY") {
      setGraph(await api<Graph>(`/projects/${value.project_id}/snapshots/${value.snapshot_id}/graph`));
    }
  };
  const showResult = async (result: Result) => {
    const rows = await refresh();
    const row = rows.find(value => value.snapshot_id === result.snapshotId);
    if (row) await inspect(row);
    await onJob(result.jobId);
    setNotice(result.message ?? "Documents saved and projected to Neo4j. Review is still pending.");
  };
  const upload = () => action(async () => {
    if (!files.length || files.length > 5 || files.some(file => file.size > 1_000_000) || files.reduce((sum, file) => sum + file.size, 0) > 2_000_000) {
      throw new Error("Choose 1–5 files, up to 1 MB each and 2 MB total.");
    }
    const documents = await Promise.all(files.map(async file => {
      const extension = file.name.split(".").pop()?.toLowerCase();
      const kind = extension === "json" ? "OPENAPI" : extension === "md" ? "MARKDOWN" : extension === "txt" ? "TEXT" : null;
      if (!kind) throw new Error("Choose OpenAPI .json, .md or .txt files. YAML, PDF and image diagrams are not supported yet.");
      return { name: file.name, kind, body: await file.text() };
    }));
    await showResult(await api<Result>(`/projects/${encodeURIComponent(project)}/imports`, { documents }));
  });
  const viewSource = async (id: string, name: string) => {
    if (!selected) return;
    const value = await api<{ body: string; content_sha256: string }>(`/projects/${selected.project_id}/documents/${id}`);
    setSource({ name, body: value.body, hash: value.content_sha256 });
  };

  return <section>
    <div className="section-head"><h2>Import project documents</h2><span className="tag">Versioned sources</span></div>
    <p>Upload OpenAPI 3.0/3.1 JSON together with business rules and optional feature architecture notes in Markdown or text. Designs can describe service calls, database changes, transactions, retries and failures. Review the extracted evidence before approving a context snapshot.</p>
    <div className="controls">
      <label>Project ID<input value={project} maxLength={40} onChange={e => setProject(e.target.value)} placeholder="library-docs" /></label>
      <label>Documents<input type="file" multiple accept=".json,.md,.txt" onChange={e => setFiles(Array.from(e.target.files ?? []))} /></label>
      <button disabled={busy} onClick={upload}>{busy ? "Working…" : "Import documents"}</button>
    </div>
    <p className="hint">Up to five files, 1 MB each, 2 MB total. The library and foundation project IDs are reserved for the demo. YAML and remote references are not supported yet.</p>
    {error && <p role="alert" className="error">{error}</p>}
    {notice && <p role="status" className="notice">{notice}</p>}
    <label>Saved imports<select value={selected?.snapshot_id ?? ""} disabled={busy} onChange={e => {
      const row = imports.find(value => value.snapshot_id === e.target.value);
      if (row) void action(() => inspect(row));
    }}><option value="" disabled>Select a snapshot</option>{imports.map(value => <option key={value.snapshot_id} value={value.snapshot_id}>{value.project_id} · {value.snapshot_id.slice(0, 15)} · {value.import_status}</option>)}</select></label>
    {selected && <>
      <p className="mono">{selected.snapshot_id}</p>
      <ul>{selected.warnings.map(warning => <li key={warning}>{warning}</li>)}</ul>
      <div className="controls">
        <button className="secondary" disabled={busy} onClick={() => action(() => onJob(selected.job_id))}>View import artifacts and rating</button>
        <button className="secondary" disabled={busy} onClick={() => action(async () => showResult(await api<Result>(`/projects/${selected.project_id}/snapshots/${selected.snapshot_id}/retry`, {})))}>Retry graph projection</button>
      </div>
      <h3>Source documents</h3>
      <ul>{selected.documents.map(doc => <li key={doc.id}><button className="link-button" disabled={busy} onClick={() => action(() => viewSource(doc.id, doc.name))}>{doc.name}</button> · {doc.kind}</li>)}</ul>
      {graph && <>
        <h3>Graph facts</h3>
        <p>Read from {graph.storage}: {graph.nodes.length} nodes and {graph.edges.length} relationships. Unreviewed facts cannot be used to plan tests.</p>
        <div className="table-wrap"><table><thead><tr><th>Fact</th><th>Type</th><th>Review</th><th>Source</th></tr></thead><tbody>{graph.nodes.map(node => <tr key={node.id}>
          <td>{node.method ? `${node.method} ${node.path}` : node.name ?? node.id}{node.method && <small>{node.id}</small>}</td><td>{node.kind}</td><td>{node.reviewStatus}</td>
          <td>{node.documentId && <button className="link-button" disabled={busy} onClick={() => action(() => viewSource(node.documentId!, node.id))}>{node.sourceLocation}</button>}</td>
        </tr>)}</tbody></table></div>
        <details><summary>Relationships and evidence</summary><pre>{JSON.stringify(graph.edges, null, 2)}</pre></details>
      </>}
      {source && <details open><summary>{source.name}</summary><p className="mono">SHA-256: {source.hash}</p><pre>{source.body}</pre></details>}
      {selected.import_status === "READY" && <GraphReview key={`${selected.project_id}/${selected.snapshot_id}`} project={selected.project_id} snapshot={selected.snapshot_id} onJob={onJob} />}
    </>}
  </section>;
}
