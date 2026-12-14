import { useState } from "react";
import { api } from "./api";
import { OpenRouterModels } from "./OpenRouterModels";

export type Assessment = {
  rating: number | null;
  reason: string;
  questions: string[];
  evidence: string[];
  lesson?: { suggestion: string; snapshot: string };
  referenceJob?: string;
  reviewAvailable: boolean;
  geminiModel?: string;
  openRouterAvailable: boolean;
  critique?: {
    model: string;
    state: string;
    message?: string;
    findings?: { question: number; artifact: string; pointer: string; quote: string; suggestion: string }[];
  };
};

type Preview = { hash: string; payload: unknown };

export function AssessmentPanel({ id, score, artifacts, onOpen }: {
  id: string;
  score: Assessment;
  artifacts: { name: string; id: string }[];
  onOpen: (id: string) => void;
}) {
  const [preview, setPreview] = useState<Preview>();
  const [provider, setProvider] = useState(score.geminiModel ? "gemini" : "openrouter");
  const [routerModel, setRouterModel] = useState("");
  const model = provider === "gemini" ? score.geminiModel : routerModel;
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");
  const [saved, setSaved] = useState<Assessment["critique"]>();
  const critique = saved ?? score.critique;
  async function request(send: boolean) {
    setPending(true);
    setError("");
    try {
      if (send && preview) {
        const job = await api<{ assessment: Assessment }>(`/jobs/${id}/critique`, { provider, model, hash: preview.hash });
        setSaved(job.assessment.critique);
        setPreview(undefined);
      } else setPreview(await api<Preview>(`/jobs/${id}/review-preview`));
    } catch (error) {
      setError(error instanceof Error ? error.message : "Could not load review.");
      setPreview(undefined);
    } finally { setPending(false); }
  }

  return <div className="assessment">
    <h3>Automated assessment {score.rating && <span className="badge">{score.rating}/5</span>}</h3>
    <p>{score.reason}</p>
    {!!score.questions.length && <ul>{score.questions.map(q => <li key={q}>{q}</li>)}</ul>}
    {score.lesson && <p>Verified contract reminder · {score.lesson.suggestion}</p>}
    <div className="assessment-links">
      {artifacts.filter(a => score.evidence.includes(a.name)).map(a =>
        <a key={a.id} href={`/api/artifacts/${a.id}`}>{a.name}</a>)}
      {score.referenceJob && <button className="link-button" onClick={() => onOpen(score.referenceJob!)}>Open paired reference run</button>}
    </div>
    {critique ? <>
      <h3>Model review · {critique.model}</h3>
      <p>{critique.message ?? (critique.state === "completed"
        ? critique.findings?.length ? "Suggestions only. Check the cited evidence before using them." : "No supported suggestions."
        : `Review ${critique.state}. Reopen this job to check its status.`)}</p>
      {critique.findings?.map((f,i) => <div key={i}>
        <strong>{score.questions[f.question]}</strong>
        <p>{f.suggestion}</p>
        <small>“{f.quote}” · {f.artifact} · {f.pointer}</small>
      </div>)}
    </> : !!score.questions.length && (score.reviewAvailable ? <>
      <button className="secondary" disabled={pending} aria-expanded={!!preview}
        onClick={() => preview ? setPreview(undefined) : request(false)}>
        {preview ? "Hide review preview" : "Preview AI review"}
      </button>
      {preview && <>
        <label>Review provider<select value={provider} disabled={pending} onChange={e => setProvider(e.target.value)}>
          {score.geminiModel && <option value="gemini">Google Gemini · {score.geminiModel}</option>}
          {score.openRouterAvailable && <option value="openrouter">OpenRouter · free models</option>}
        </select></label>
        <p>One attempt per job. Check the evidence below before sending it to {provider === "gemini" ? "Google" : "OpenRouter and the selected model provider"}.</p>
        {provider === "gemini" && <p>For free use, the Google project must have billing disabled. TestWeaver cannot verify its billing tier.</p>}
        <pre tabIndex={0} aria-label="Evidence to send">{JSON.stringify(preview.payload,null,2)}</pre>
        {provider === "openrouter" && <OpenRouterModels value={routerModel} onChange={setRouterModel} disabled={pending} freeOnly />}
        <button disabled={!model || pending} onClick={() => request(true)}>Send this evidence for review</button>
      </>}
    </> : <small>Model review requires a Gemini or OpenRouter key and is disabled in benchmark mode.</small>)}
    {pending && <p role="status">{preview ? "Reviewing evidence…" : "Loading preview…"}</p>}
    {error && <p className="error" role="alert">{error}</p>}
  </div>;
}
