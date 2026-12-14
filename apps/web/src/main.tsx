import { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { api } from "./api";
import { ContextPlanner } from "./ContextPlanner";
import { DocumentImports } from "./DocumentImports";
import { ScenarioEditor } from "./ScenarioEditor";
import { FailedPlanEditor } from "./FailedPlanEditor";
import { AssessmentPanel, type Assessment } from "./AssessmentPanel";
import "./style.css";

type Step = {
  id: string;
  type: string;
  operationId?: string;
  expectedStatus?: number;
  check?: { queryId: string };
  status?: string;
  durationMs?: number;
  message?: string;
};
type Scenario = {
  id: string;
  project_id: string;
  content_sha256: string;
  approved_at: string | null;
  superseded_by: string | null;
  body: {
    name: string;
    version: number;
    steps: Step[];
    assumptions: string[];
    unresolvedQuestions: { id: string; text: string; required: boolean }[];
    [key: string]: unknown;
  };
};
type Job = {
  id: string;
  project_id: string;
  scenario_id: string | null;
  workflow: string;
  kind: string;
  status: string;
  target: string | null;
  created_at: string;
  flagged: boolean;
  rating: number | null;
};
const jobTypes: Record<string, string> = {
  IMPORT: "Document import", EXTRACTION: "Fact extraction", REVIEW: "Graph review",
  SCENARIO: "Scenario planning", GENERATION: "Test generation", EXECUTION: "Test execution",
};
const statuses = ["QUEUED", "RUNNING", "PASSED", "FAILED", "ERROR", "TIMED_OUT", "CANCELLED"];
const statusLabel = (value: string) => value[0] + value.slice(1).toLowerCase().replace("_", " ");

function JobHistory({ visible, busy, open }: { visible: boolean; busy: boolean; open: (id: string) => void }) {
  const [search, setSearch] = useState("");
  const [kind, setKind] = useState("");
  const [status, setStatus] = useState("");
  const [expanded, setExpanded] = useState(false);
  const [paging, setPaging] = useState({ offset: 0, cutoff: "" });
  const [rows, setRows] = useState<(Job & { total: number })[] | null>(null);
  const [failure, setFailure] = useState("");
  const [flagged, setFlagged] = useState(false);
  const filtered = Boolean(search.trim() || kind || status || flagged);
  const limit = expanded || filtered ? 20 : 5;
  const total = rows?.[0]?.total ?? 0;
  const resetPage = () => setPaging({ offset: 0, cutoff: "" });

  useEffect(() => {
    if (!visible) return;
    let current = true;
    let timer: ReturnType<typeof setTimeout>;
    const params = new URLSearchParams({ search: search.trim(), kind, status, flagged: String(flagged), offset: String(paging.offset), limit: String(limit) });
    if (paging.cutoff) params.set("createdBefore", paging.cutoff);
    const load = async () => {
      try {
        const list = await api<(Job & { total: number })[]>(`/jobs?${params}`);
        if (!current) return;
        if (!list.length && paging.offset) return resetPage();
        setRows(list);
        if (list.some(job => !complete(job.status))) timer = setTimeout(load, 2000);
      } catch (error) {
        if (current) setFailure(errorText(error));
      }
    };
    setRows(null);
    setFailure("");
    timer = setTimeout(load, search ? 250 : 0);
    return () => { current = false; clearTimeout(timer); };
  }, [visible, paging, search, kind, status, flagged, limit]);

  function move(offset: number) {
    setPaging({ offset, cutoff: paging.cutoff || rows![0].created_at });
    document.getElementById("history-heading")?.focus();
  }
  return <section hidden={!visible} className="history">
    <div className="job-tools">
      <label>Search all jobs
        <input type="search" placeholder="Project, workflow, target or job ID" value={search}
          onChange={e => { setSearch(e.target.value); resetPage(); }} />
      </label>
      <label>Job type<select value={kind} onChange={e => { setKind(e.target.value); resetPage(); }}>
        <option value="">All types</option>
        {Object.entries(jobTypes).map(([id, label]) => <option key={id} value={id}>{label}</option>)}
      </select></label>
      <label>Status<select value={status} onChange={e => { setStatus(e.target.value); resetPage(); }}>
        <option value="">All statuses</option>
        {statuses.map(id => <option key={id} value={id}>{statusLabel(id)}</option>)}
      </select></label>
      <button className="secondary" onClick={resetPage}>Refresh</button>
      <label className="checkbox review-filter"><input type="checkbox" checked={flagged}
        onChange={e => { setFlagged(e.target.checked); resetPage(); }} />Flagged for review</label>
    </div>
    <div className="section-head">
      <h2 id="history-heading" tabIndex={-1}>{filtered ? "Matching jobs" : expanded ? "All jobs" : "Recent jobs"}</h2>
      {filtered ? <button className="link-button" onClick={() => {
        setSearch(""); setKind(""); setStatus(""); setFlagged(false); resetPage();
      }}>Clear filters</button> : (expanded || total > 5) &&
        <button className="link-button" onClick={() => { setExpanded(!expanded); resetPage(); }}>
          {expanded ? "Show latest 5" : `See all ${total} jobs`}
        </button>}
    </div>
    {failure && <p role="alert" className="error">{failure} Select Refresh to retry.</p>}
    <div className="history-count" role="status">
      {!rows ? !failure && "Loading jobs…" : total
        ? `${paging.offset + 1}–${paging.offset + rows.length} of ${total} · Newest first`
        : filtered ? "No matching jobs. Try a different search or clear the filters." : "No jobs yet. Import documents to get started."}
    </div>
    {!!rows?.length && <>
      <div className="job-grid job-columns" aria-hidden="true">
        <span>Job</span><span>Project / workflow</span><span>Status</span><span>Created</span><span>Your rating</span>
      </div>
      <ul className="job-list">{rows.map(job => <li key={job.id}>
        <button className="job-grid job-row" disabled={busy} onClick={() => open(job.id)}>
          <span><strong>{jobTypes[job.kind] ?? job.kind}</strong><small className="mono" title={job.id}>{job.id.slice(0, 8)}{job.flagged && " · Review"}</small></span>
          <span className="job-project">{job.project_id}<small>{job.workflow}{job.target && ` · ${job.target}`}</small></span>
          <span className={`badge ${job.status.toLowerCase()}`}>{statusLabel(job.status)}</span>
          <time dateTime={job.created_at}>{new Date(job.created_at).toLocaleDateString()}<small>{new Date(job.created_at).toLocaleTimeString()}</small></time>
          <span className="job-rating">{job.rating ? `${job.rating}/5` : "Unrated"}</span>
          <span className="job-arrow" aria-hidden="true">›</span>
        </button>
      </li>)}</ul>
      {limit === 20 && total > limit && <nav className="job-pagination" aria-label="Job pages">
        <button className="secondary" disabled={!paging.offset} onClick={() => move(paging.offset - limit)}>Previous</button>
        <span>Page {paging.offset / limit + 1} of {Math.ceil(total / limit)}</span>
        <button className="secondary" disabled={paging.offset + limit >= total} onClick={() => move(paging.offset + limit)}>Next</button>
      </nav>}
    </>}
  </section>;
}
type Feedback = {
  rating: number;
  worked: string;
  failed: string;
  suggestion: string;
  reusable: boolean;
};
type Detail = Job & {
  assessment?: Assessment;
  result: {
    message?: string;
    status?: string;
    steps?: Step[];
    cleanup?: { status: string };
    [key: string]: unknown;
  };
  artifacts: { id: string; name: string; size: number; sha256: string }[];
  feedback: Feedback[];
  feedback_context: unknown[];
};
type Snapshot = {
  id: string;
  import_status: string;
  node_count: number;
  edge_count: number;
};
const complete = (status: string) =>
  ["PASSED", "FAILED", "ERROR", "CANCELLED", "TIMED_OUT"].includes(status);
const errorText = (error: unknown) =>
  error instanceof Error ? error.message : "Request failed";

const pages = {
  sources: "Project sources",
  scenarios: "Test scenarios",
  history: "Job history",
} as const;
type Page = keyof typeof pages;
const navIcons: Record<Page, string> = {
  sources: "M3 7h6l2 2h10v10H3z M4 7V5h6l2 2h7",
  scenarios: "M4 4h5v5H4z M15 15h5v5h-5z M6.5 10v7.5H14",
  history: "M3 10a9 9 0 1 1 2 8 M3 5v5h5 M12 7v5l3 2",
};

function App() {
  const [page, setPage] = useState<Page>("sources");
  const [projects, setProjects] = useState<{project_id: string; active_snapshot_id: string | null}[]>([]);
  const [selectedProject, setSelectedProject] = useState("");
  const project = selectedProject || projects[0]?.project_id || "library";
  const importedProject = projects.find(row => row.project_id === project);
  const [workflow, setWorkflow] = useState("library-cycle");
  const [target, setTarget] = useState("reference");
  const [scenario, setScenario] = useState<Scenario | null>(null);
  const [detail, setDetail] = useState<Detail | null>(null);
  const [snapshots, setSnapshots] = useState<Snapshot[]>([]);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);

  const refresh = async () => {
    const [context, imported] = await Promise.all([
      api<{ snapshots: Snapshot[] }>("/foundation"),
      api<typeof projects>("/projects"),
    ]);
    setProjects(imported);
    setSnapshots(context.snapshots);
  };
  const selectJob = async (id: string) => {
    const job = await api<Detail>(`/jobs/${id}`);
    setDetail(job);
    if (job.scenario_id) {
      const draft = await api<Scenario>(`/scenarios/${job.scenario_id}`);
      setSelectedProject(draft.project_id);
      setScenario(draft);
    } else setScenario(null);
    return job;
  };
  const action = async (work: () => Promise<void>) => {
    setBusy(true);
    setError("");
    setNotice("");
    try {
      await work();
      await refresh();
    } catch (error) {
      setError(errorText(error));
      await refresh().catch(() => {});
    } finally {
      setBusy(false);
    }
  };
  useEffect(() => {
    void refresh().catch((error) => setError(errorText(error)));
  }, []);
  const hasActive = detail && !complete(detail.status);
  useEffect(() => {
    if (!hasActive) return;
    const timer = setInterval(() => {
      void refresh().catch((error) => setError(errorText(error)));
      if (detail && !complete(detail.status))
        void api<Detail>(`/jobs/${detail.id}`)
          .then(updated => setDetail(current => current?.id === updated.id ? updated : current))
          .catch((error) => setError(errorText(error)));
    }, 2000);
    return () => clearInterval(timer);
  }, [hasActive, detail?.id, detail?.status]);

  const prepare = () =>
    action(async () => {
      const result = await api<{ scenarioId: string; jobId: string }>(
        "/library/scenarios",
        { workflow },
      );
      await selectJob(result.jobId);
    });
  const approve = () =>
    action(async () => {
      if (!scenario) return;
      await api(`/scenarios/${scenario.id}/approve`, {
        contentHash: scenario.content_sha256,
      });
      setScenario(await api<Scenario>(`/scenarios/${scenario.id}`));
      setNotice("This scenario version is approved.");
    });
  const generateOrRun = (run: boolean) =>
    action(async () => {
      if (!scenario) return;
      const result = await api<{ jobId: string }>(
        `/scenarios/${scenario.id}/${run ? "runs" : "generate"}`,
        run ? { target } : {},
      );
      await selectJob(result.jobId);
      setPage("history");
    });

  return (
    <>
      <a className="skip" href="#workspace">Skip to workspace</a>
      <aside className="rail">
        <div className="brand"><span aria-hidden="true" className="weave" />TestWeaver</div>
        <nav aria-label="Workspace" className="navigation">
          {(Object.keys(pages) as Page[]).map(key => <button key={key}
            aria-current={page === key ? "page" : undefined} onClick={() => { if (key === "history") setDetail(null); setPage(key); }}>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d={navIcons[key]} /></svg>
            {pages[key]}
          </button>)}
        </nav>
      </aside>
      <main id="workspace" tabIndex={-1}>
        <div className="workspace-name">Test workspace <span aria-hidden="true">/</span> {pages[page]}</div>
        <h1>{pages[page]}</h1>
      {error && (
        <div role="alert" className="error">
          {error}
        </div>
      )}
      {notice && (
        <p role="status" className="notice">
          {notice}
        </p>
      )}
      <div hidden={page !== "sources"}>
        <DocumentImports onSelectProject={setSelectedProject} onJob={async (id, openHistory) => {
          const job = await selectJob(id);
          if (openHistory) setPage("history");
          else if (job.kind === "SCENARIO") setPage(job.scenario_id ? "scenarios" : "history");
          await refresh();
        }} />
      </div>
      <div hidden={page !== "scenarios"}>
      <section>
        <h2>Prepare a scenario</h2>
        <label>Project
          <select value={project} disabled={busy} onChange={e => setSelectedProject(e.target.value)}>
            <option value="library">Built-in library demo</option>
            {projects.map(row => <option key={row.project_id} value={row.project_id}>{row.project_id}</option>)}
          </select>
        </label>
        {project === "library" ? <>
        <div className="controls">
          <label>
            Workflow
            <select
              value={workflow}
              onChange={(event) => setWorkflow(event.target.value)}
            >
              <option value="library-cycle">Import, borrow and return</option>
              <option value="vendor-timeout">Catalog timeout</option>
              <option value="catalog-errors">Duplicate imports and catalog errors</option>
            </select>
          </label>
          <button disabled={busy} onClick={prepare}>
            {busy ? "Working…" : "Prepare scenario"}
          </button>
        </div>
        <details>
          <summary>Context snapshots</summary>
          {snapshots.map((snapshot) => (
            <p key={snapshot.id}>
              {snapshot.id}: {snapshot.import_status} ·{" "}
              {snapshot.node_count ?? 0} nodes, {snapshot.edge_count ?? 0}{" "}
              relationships
            </p>
          ))}
        </details>
        </> : importedProject?.active_snapshot_id ? (
          <ContextPlanner key={project + importedProject.active_snapshot_id} project={project}
            revision={importedProject.active_snapshot_id} uploadedOnly onJob={async id => {
              const job = await selectJob(id);
              setPage(job.scenario_id ? "scenarios" : "history");
              await refresh();
            }} />
        ) : <p>Approve this project’s graph in <button className="link-button" onClick={() => setPage("sources")}>Project sources</button> to start planning.</p>}
      </section>
      {scenario && scenario.project_id === project && (
        <section>
          <div className="section-head">
            <h2>{scenario.body.name}</h2>
            <span className="tag">
              {scenario.superseded_by ? "Superseded" : scenario.approved_at ? "Approved" : "Draft"} · v
              {scenario.body.version}
            </span>
          </div>
          <ol className="steps">
            {scenario.body.steps.map((step) => (
              <li key={step.id}>
                <strong>{step.id}</strong>
                <span>
                  {step.operationId ?? step.check?.queryId}{" "}
                  {step.expectedStatus && `→ HTTP ${step.expectedStatus}`}
                </span>
              </li>
            ))}
          </ol>
          {scenario.body.assumptions.length > 0 && <>
            <h3>Assumptions to review</h3>
            <ul>{scenario.body.assumptions.map((assumption, index) => <li key={index}>{assumption}</li>)}</ul>
          </>}
          {scenario.body.unresolvedQuestions.length > 0 && <>
            <h3>Unresolved questions</h3>
            <ul>{scenario.body.unresolvedQuestions.map(question => <li key={question.id}>
              {question.text} {question.required && <strong>— blocks approval</strong>}
            </li>)}</ul>
            <p>Resolve missing information in a new draft before approving this scenario.</p>
          </>}
          <details>
            <summary>Scenario and source references</summary>
            <pre>{JSON.stringify(scenario.body, null, 2)}</pre>
          </details>
          {scenario.superseded_by ? <p className="notice">This version is superseded. <button className="link-button" onClick={() => action(async () => { setScenario(await api<Scenario>(`/scenarios/${scenario.superseded_by}`)); })}>Open the newer draft</button></p> : <ScenarioEditor key={scenario.id} body={scenario.body} busy={busy} onSave={body => action(async () => {
            const result = await api<{scenarioId: string; jobId: string}>(`/scenarios/${scenario.id}/revisions`, {contentHash: scenario.content_sha256, body});
            await selectJob(result.jobId);
            setNotice("New draft saved. Earlier approval does not apply to this version.");
          })} />}
          <div className="controls">
            {!scenario.approved_at && !scenario.superseded_by && (
              <button disabled={busy || scenario.body.unresolvedQuestions.some(question => question.required)} onClick={approve}>
                Approve version {scenario.body.version}
              </button>
            )}
            <button
              disabled={busy || !scenario.approved_at || !!scenario.superseded_by}
              onClick={() => generateOrRun(false)}
            >
              Generate Maven project
            </button>
            {scenario.body.environmentRef === "uploaded-api" ? <p className="hint">Download the Maven project and set TEST_BASE_URL for your test deployment. Run it locally with mvn test. Database steps also need your PostgreSQL connection settings.</p> : <>
            <label>
              Test target
              <select
                value={target}
                onChange={(event) => setTarget(event.target.value)}
              >
                <option value="reference">Reference library</option>
                <option value="missing-stock-update">
                  Seeded inventory defect
                </option>
              </select>
            </label>
            <button
              disabled={busy || !scenario.approved_at || !!scenario.superseded_by}
              onClick={() => generateOrRun(true)}
            >
              Run tests
            </button>
            </>}
          </div>
        </section>
      )}
      </div>
      <div hidden={page !== "history"}>
      {detail && (
        <section id="job-detail" tabIndex={-1} aria-label="Selected job">
          <button className="link-button job-back" onClick={() => {
            setDetail(null);
            requestAnimationFrame(() => document.getElementById("history-heading")?.focus());
          }}>← Back to jobs</button>
          <div className="section-head">
            <h2>{jobTypes[detail.kind] ?? detail.kind} · {detail.project_id}</h2>
            <span className={`badge ${detail.status.toLowerCase()}`}>
              {detail.status}
            </span>
          </div>
          <p className="mono">{detail.id}</p>
          {scenario && <button className="secondary" onClick={() => { setSelectedProject(scenario.project_id); setPage("scenarios"); }}>Open scenario</button>}
          {detail.kind === "EXECUTION" && (!complete(detail.status) ?
            <button disabled={busy} onClick={() => action(async () => {
              await api(`/jobs/${detail.id}/cancel`, {});
              await selectJob(detail.id);
              setNotice("Cancellation requested. Running jobs finish after worker cleanup.");
            })}>Cancel execution</button> :
            <a href={`/api/jobs/${detail.id}/report`}>Download shareable execution summary</a>)}
          {!complete(detail.status) && (
            <p role="status">
              {detail.status === "QUEUED"
                ? "Waiting for the local worker. Start it with npm run worker if it is not running."
                : "The worker is executing this job."}
            </p>
          )}
          {detail.result.message && <p>{detail.result.message}</p>}
          {detail.kind === "SCENARIO" && detail.status === "ERROR" && detail.artifacts.some(artifact => artifact.name === "provider-output.json") &&
            <FailedPlanEditor key={detail.id} jobId={detail.id} artifactId={detail.artifacts.find(artifact => artifact.name === "provider-output.json")!.id}
              onJob={async id => { await selectJob(id); setPage("scenarios"); await refresh(); }} />}
          {detail.result.steps && (
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Step</th>
                    <th>Outcome</th>
                    <th>Duration</th>
                    <th>Evidence</th>
                  </tr>
                </thead>
                <tbody>
                  {detail.result.steps.map((step) => (
                    <tr key={step.id}>
                      <td>{step.id}</td>
                      <td><span className={`badge ${step.status?.toLowerCase()}`}>{step.status}</span></td>
                      <td>
                        {step.durationMs === undefined
                          ? "—"
                          : `${step.durationMs} ms`}
                      </td>
                      <td>
                        <details>
                          <summary>View</summary>
                          <pre>{JSON.stringify(step, null, 2)}</pre>
                        </details>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {detail.assessment && <AssessmentPanel key={detail.id} score={detail.assessment} id={detail.id}
            artifacts={detail.artifacts} onOpen={id => action(async () => {
              await selectJob(id);
              document.getElementById("job-detail")?.focus();
            })} />}
          <h3>Saved artifacts</h3>
          {detail.artifacts.length ? (
            <ul>
              {detail.artifacts.map((artifact) => (
                <li key={artifact.id}>
                  <a href={`/api/artifacts/${artifact.id}`}>{artifact.name}</a>{" "}
                  <small>{artifact.size.toLocaleString()} bytes</small>
                  <details>
                    <summary>SHA-256</summary>
                    <code>{artifact.sha256}</code>
                  </details>
                </li>
              ))}
            </ul>
          ) : (
            <p>Artifacts will appear when the job finishes.</p>
          )}
          <details>
            <summary>
              Feedback supplied to this job ({detail.feedback_context.length})
            </summary>
            <pre>{JSON.stringify(detail.feedback_context, null, 2)}</pre>
          </details>
          {complete(detail.status) && (
            <FeedbackForm
              key={`${detail.id}-${detail.feedback.length}`}
              initial={detail.feedback[0]}
              busy={busy}
              onSave={(value) =>
                action(async () => {
                  await api(`/jobs/${detail.id}/feedback`, value);
                  await selectJob(detail.id);
                  setNotice(
                    "Feedback saved. Reusable notes will be included in later jobs for this project and workflow.",
                  );
                })
              }
            />
          )}
        </section>
      )}
      <JobHistory visible={page === "history" && !detail} busy={busy} open={id => action(async () => {
        await selectJob(id);
        requestAnimationFrame(() => document.getElementById("job-detail")?.focus());
      })} />
      </div>
      </main>
    </>
  );
}

function FeedbackForm({
  initial,
  busy,
  onSave,
}: {
  initial?: Feedback;
  busy: boolean;
  onSave: (value: Feedback) => void;
}) {
  const [value, setValue] = useState<Feedback>(
    initial ?? {
      rating: 3,
      worked: "",
      failed: "",
      suggestion: "",
      reusable: false,
    },
  );
  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        onSave(value);
      }}
    >
      <h3>Your rating</h3>
      <p>
        Rate usefulness separately from the test outcome. A test that finds a
        defect can still be a useful result.
      </p>
      <label>
        Usefulness
        <select
          value={value.rating}
          onChange={(event) =>
            setValue({ ...value, rating: Number(event.target.value) })
          }
        >
          {[1, 2, 3, 4, 5].map((rating) => (
            <option key={rating} value={rating}>
              {rating} / 5
            </option>
          ))}
        </select>
      </label>
      {([
        ["worked", "What worked"],
        ["failed", "What went wrong"],
        ["suggestion", "What should change next time"],
      ] as const).map(([field, label]) => (
        <label key={field}>
          {label}
          <textarea
            maxLength={2000}
            value={value[field]}
            onChange={(event) =>
              setValue({ ...value, [field]: event.target.value })
            }
          />
        </label>
      ))}
      <label className="checkbox">
        <input
          type="checkbox"
          checked={value.reusable}
          onChange={(event) =>
            setValue({ ...value, reusable: event.target.checked })
          }
        />
        Use this feedback in later jobs for the same workflow
      </label>
      <p className="hint">
        Reusable notes are included in later planning prompts for this project
        and workflow. They do not change saved tests or results. New scenarios
        still require review and approval.
      </p>
      <button disabled={busy}>Save feedback</button>
    </form>
  );
}
createRoot(document.getElementById("root")!).render(<App />);
