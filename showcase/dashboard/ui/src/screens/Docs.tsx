import { useEffect, useState } from "react";
import Markdown from "react-markdown";
import remarkGfm from "remark-gfm";
import { Button } from "@/components/ui/button";
import { get } from "@/app/api";
import { ErrorText, Section } from "@/app/components";

const paths: Record<string, string> = { README: "README.md", ORIGIN: "ORIGIN.md", ACCEPTANCE: "ACCEPTANCE.md", DEPLOYMENT: "deploy/DEPLOYMENT.md", QA: "qa/QA.md" };

/** One of an app's documents, rendered (react-markdown renders no raw HTML). */
export function Docs({ id, doc }: { id: string; doc: string }) {
  const [text, setText] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  useEffect(() => {
    let active = true;      // only the current route's answer may land (a slow earlier one is dropped)
    setText(null);
    setError(null);
    get<string>(`/api/apps/${id}/docs/${doc}`)
      .then((t) => active && setText(t))
      .catch((e) => active && setError(e));
    return () => {
      active = false;
    };
  }, [id, doc]);
  return (
    <Section title={<span>showcase/{id}/<code className="font-mono">{paths[doc] ?? doc}</code></span>} testId="docs" actions={<a href="#/"><Button size="sm" variant="ghost">Back</Button></a>}>
      <ErrorText error={error} />
      {text != null && <Prose text={text} />}
    </Section>
  );
}

/** The newest local QA report (qa/reports/…/report.md); reports are git-ignored, so only local runs have them. */
export function QaReport({ id }: { id: string }) {
  const [report, setReport] = useState<{ folder: string; markdown: string } | null>(null);
  const [error, setError] = useState<unknown>(null);
  useEffect(() => {
    let active = true;
    setReport(null);
    setError(null);
    get<{ folder: string; markdown: string }>(`/api/apps/${id}/qa/latest`)
      .then((r) => active && setReport(r))
      .catch((e) => active && setError(e));
    return () => {
      active = false;
    };
  }, [id]);
  return (
    <Section title={report ? `QA report ${report.folder}` : "Latest QA report"} testId="qa-report" actions={<a href="#/"><Button size="sm" variant="ghost">Back</Button></a>}>
      <ErrorText error={error} />
      {report && <Prose text={report.markdown} />}
    </Section>
  );
}

function Prose({ text }: { text: string }) {
  return (
    <article data-testid="doc-body" className="max-w-none space-y-3 text-sm leading-relaxed [&_a]:text-primary [&_code]:font-mono [&_code]:text-xs [&_h1]:text-xl [&_h1]:font-semibold [&_h2]:mt-4 [&_h2]:text-lg [&_h2]:font-semibold [&_h3]:font-semibold [&_li]:ml-5 [&_ol]:list-decimal [&_pre]:overflow-auto [&_pre]:rounded-md [&_pre]:bg-muted [&_pre]:p-3 [&_table]:w-full [&_td]:border [&_td]:px-2 [&_td]:py-1 [&_th]:border [&_th]:px-2 [&_th]:py-1 [&_th]:text-left [&_ul]:list-disc">
      <Markdown remarkPlugins={[remarkGfm]}>{text}</Markdown>
    </article>
  );
}
