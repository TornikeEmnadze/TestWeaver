import { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { api } from "./api";
import { ContextPlanner } from "./ContextPlanner";
import { DocumentImports } from "./DocumentImports";
import { ScenarioEditor } from "./ScenarioEditor";
import { FailedPlanEditor } from "./FailedPlanEditor";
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
  scenario_id: string | null;
  workflow: string;
  kind: string;
  status: string;
  target: string;
  created_at: string;
  rating: number | null;
};
type Feedback = {
  rating: number;
  worked: string;
  failed: string;
  suggestion: string;
  reusable: boolean;
};
type Detail = Job & {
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
  const [jobs, setJobs] = useState<Job[] | null>(null);
  const [detail, setDetail] = useState<Detail | null>(null);
  const [snapshots, setSnapshots] = useState<Snapshot[]>([]);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);

  const refresh = async () => {
    const [list, context, imported] = await Promise.all([
      api<Job[]>("/jobs"),
      api<{ snapshots: Snapshot[] }>("/foundation"),
      api<typeof projects>("/projects"),
    ]);
    setProjects(imported);
    setJobs(list);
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
  const hasActive = jobs?.some((job) => !complete(job.status));
  useEffect(() => {
    if (!hasActive) return;
    const timer = setInterval(() => {
      void refresh().catch((error) => setError(errorText(error)));
      if (detail && !complete(detail.status))
        void api<Detail>(`/jobs/${detail.id}`)
          .then(setDetail)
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
            aria-current={page === key ? "page" : undefined} onClick={() => setPage(key)}>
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
          <div className="section-head">
            <h2>Job details</h2>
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
      <section>
        <div className="section-head">
          <h2>Recorded jobs</h2>
          <button
            className="secondary"
            disabled={busy}
            onClick={() => action(refresh)}
          >
            Refresh
          </button>
        </div>
        {jobs === null ? <p>{error ? "Job history is unavailable." : "Loading jobs…"}</p> : jobs.length === 0 ? (
          <p>No jobs yet. Prepare a scenario to get started.</p>
        ) : (
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>Job</th>
                  <th>Workflow</th>
                  <th>Outcome</th>
                  <th>Rating</th>
                </tr>
              </thead>
              <tbody>
                {jobs.map((job) => (
                  <tr
                    key={job.id}
                    className={detail?.id === job.id ? "selected" : ""}
                  >
                    <td>
                      <button
                        className="link-button"
                        onClick={() => action(async () => {
                          await selectJob(job.id);
                          requestAnimationFrame(() => document.getElementById("job-detail")?.focus());
                        })}
                      >
                        {job.kind.toLowerCase()} · {job.id.slice(0, 8)}
                      </button>
                      <small>{new Date(job.created_at).toLocaleString()}</small>
                    </td>
                    <td>{job.workflow}</td>
                    <td>
                      <span className={`badge ${job.status.toLowerCase()}`}>
                        {job.status}
                      </span>
                    </td>
                    <td>{job.rating ? `${job.rating}/5` : "Unrated"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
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
      <h3>Rate this job</h3>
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
