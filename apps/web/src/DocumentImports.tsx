import { useEffect, useState } from "react";
import { api } from "./api";
import { GraphReview } from "./GraphReview";

type Source = { id: string; name: string; kind: string; sha256: string };
type Import = {
  project_id: string;
  created_at: string;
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

export function DocumentImports({ onJob, onSelectProject }: { onSelectProject: (project: string) => void; onJob: (id: string, openHistory?: boolean) => Promise<void> }) {
  const [project, setProject] = useState("library-docs");
  const [files, setFiles] = useState<File[]>([]);
  const [imports, setImports] = useState<Import[] | null>(null);
  const [dragging, setDragging] = useState(false);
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
    setSelected(value); onSelectProject(value.project_id); setGraph(null); setSource(null);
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
      const kind = file.name.endsWith(".db.json") ? "DB_MAPPINGS" : ["json", "yaml", "yml"].includes(extension ?? "") ? "OPENAPI" : extension === "md" ? "MARKDOWN" : extension === "txt" ? "TEXT" : null;
      if (!kind) throw new Error("Choose OpenAPI JSON/YAML, requirements or architecture in .md/.txt, or mappings in .db.json.");
      return { name: file.name, kind, body: await file.text() };
    }));
    await showResult(await api<Result>(`/projects/${encodeURIComponent(project)}/imports`, { documents }));
  });
  const viewSource = async (id: string, name: string) => {
    if (!selected) return;
    const value = await api<{ body: string; content_sha256: string }>(`/projects/${selected.project_id}/documents/${id}`);
    setSource({ name, body: value.body, hash: value.content_sha256 });
  };

  return <section aria-label="Project documents">
    <p className="intro">Include an API specification to generate tests. You can also save supporting documents on their own.</p>
    <div className="source-layout">
      <form className="import-form" onSubmit={e => { e.preventDefault(); void upload(); }}>
        <h2>Import documents</h2>
        <label>Project ID<input aria-describedby="project-hint" required value={project} maxLength={40} onChange={e => setProject(e.target.value)} /></label>
        <small id="project-hint">The IDs library and foundation are reserved.</small>
        <label className={dragging ? "file-tray dragging" : "file-tray"}
          onDragOver={e => { e.preventDefault(); if (!busy) setDragging(true); }}
          onDragLeave={e => { if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setDragging(false); }}
          onDrop={e => {
            e.preventDefault();
            setDragging(false);
            if (!busy && e.dataTransfer.files.length) setFiles(Array.from(e.dataTransfer.files));
          }}>
          <svg viewBox="0 0 44 44" aria-hidden="true">
            <path d="M7 15V9h15l4 4h11v7" /><path d="M5 17h13l4 4h17l-4 14H8z" />
          </svg>
          <span>{files.length ? "Replace selected files" : "Drop source files here"}</span>
          <span className="browse">Browse files</span>
          <input aria-label="Source files" type="file" multiple accept=".json,.yaml,.yml,.md,.txt" disabled={busy}
            aria-describedby="file-limits" onChange={e => setFiles(Array.from(e.target.files ?? []))} />
        </label>
        {files.length > 0 && <ul className="file-list">{files.map((file, index) => <li key={index}>{file.name}</li>)}</ul>}
        <div className="import-actions">
          <small id="file-limits">Up to 5 files · 1 MB each · 2 MB total</small>
          <button disabled={busy || !files.length}>{busy ? "Importing…" : "Import documents"}</button>
        </div>
      </form>
      <aside className="source-guide" aria-label="Supported sources">
        <h2>Source formats</h2>
        <h3>Required for test generation</h3>
        <dl>
          <dt>API specification <code>JSON / YAML</code></dt>
          <dd>OpenAPI 3.0/3.1 or Swagger 2.0 with local references.</dd>
        </dl>
        <h3>Optional sources</h3>
        <dl>
          <dt>Business requirements <code>MD / TXT</code></dt>
          <dd>Rules and expected outcomes for the workflow.</dd>
          <dt>Architecture design <code>MD / TXT</code></dt>
          <dd>Service calls, database writes, retries and failure paths.</dd>
          <dt>Database checks <code>.db.json</code></dt>
          <dd>Required only for PostgreSQL assertions. Supply named SELECT queries and their parameter order.</dd>
        </dl>
      </aside>
    </div>
    {error && <p role="alert" className="error">{error}</p>}
    {notice && <p role="status" className="notice">{notice}</p>}
    <h2>Saved imports</h2>
    {imports === null ? <p>{error ? "Could not load saved imports." : "Loading imports…"}</p> :
      !imports.length ? <p>Your imported snapshots will appear here.</p> :
      <div className="table-wrap import-history" tabIndex={0} role="region" aria-label="Saved snapshots">
        <table><thead><tr><th>Project / snapshot</th><th>Files</th><th>Imported</th><th>Projection</th></tr></thead>
          <tbody>{imports.map(row => <tr key={row.snapshot_id} className={selected?.snapshot_id === row.snapshot_id ? "selected" : undefined}>
            <td><button className="link-button" disabled={busy} aria-pressed={selected?.snapshot_id === row.snapshot_id}
              onClick={() => action(() => inspect(row))}>{row.project_id}</button><small className="mono">{row.snapshot_id.slice(-12)}</small></td>
            <td>{row.documents.length}</td><td>{new Date(row.created_at).toLocaleDateString(undefined, {month: "short", day: "numeric", year: "numeric"})}</td>
            <td><span className={`badge ${row.import_status.toLowerCase()}`}>{row.import_status}</span></td>
          </tr>)}</tbody>
        </table>
      </div>}
    {selected && <>
      <p className="mono">{selected.snapshot_id}</p>
      <ul>{selected.warnings.map(warning => <li key={warning}>{warning}</li>)}</ul>
      <div className="controls">
        <button className="secondary" disabled={busy} onClick={() => action(() => onJob(selected.job_id, true))}>View import artifacts and rating</button>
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
