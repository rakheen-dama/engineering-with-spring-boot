import { useState } from "react";
import { BookOpen, ExternalLink, FileText, Play, ScrollText, Square } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { get } from "@/app/api";
import { Banner, ErrorText, LinkOut, Mono, Section, StatusBadge } from "@/app/components";
import { useApp } from "@/app/context";
import { actionTone, actionWord, duration, healthTone, healthWord, mib, since } from "@/app/format";
import { useNow, usePolling } from "@/app/hooks";
import { useActions } from "@/app/useActions";
import type { Action, CatalogApp, Env, RunningApp } from "@/app/types";

export function Home() {
  const { state, stateError } = useApp();
  const actions = useActions();
  return (
    <div className="space-y-4">
      <Banners actions={actions} />
      {stateError != null && (
        <ErrorText error={stateError} testId="state-error" />
      )}
      {stateError != null && state && (
        <p className="text-xs text-muted-foreground" data-testid="state-stale">
          The cards below show the last state read at {new Date(state.at).toLocaleTimeString()}; they may be out of date.
        </p>
      )}
      <ErrorText error={actions.error} testId="action-error" />
      <div className="grid gap-4 lg:grid-cols-[2fr_1fr]">
        <RunningNow actions={actions} />
        <PlatformCard actions={actions} />
      </div>
      <CatalogTable actions={actions} />
      <RecentActions />
    </div>
  );
}

type Actions = ReturnType<typeof useActions>;

function Banners({ actions }: { actions: Actions }) {
  const { state, setOpenAction } = useApp();
  const now = useNow();
  if (!state) return null;
  return (
    <div className="space-y-2">
      {!state.docker && (
        <Banner tone="error" testId="banner-docker">
          <strong>Docker is not running.</strong> {state.dockerError} Start Docker Desktop: every Start is off until then.
        </Banner>
      )}
      {state.violation && (
        <Banner tone="error" testId="banner-violation">
          <strong>{state.running.length} apps are running</strong> (started outside the dashboard). Only one should run:
          <span className="ml-2 inline-flex flex-wrap gap-2">
            {state.running.map((r) => (
              <Button key={`${r.id}-${r.env}`} size="xs" variant="outline" data-testid={`violation-stop-${r.id}-${r.env}`} onClick={() => actions.stop(r.id, r.env)}>
                Stop {r.id} ({r.env})
              </Button>
            ))}
          </span>
        </Banner>
      )}
      {state.action && (
        <Banner tone="info" testId="banner-action">
          An action is running: <strong>{describe(state.action)}</strong>, {duration(now - Date.parse(state.action.startedAt))}.{" "}
          <button type="button" className="underline" data-testid="banner-action-open" onClick={() => setOpenAction(state.action!.id)}>
            Show it
          </button>
        </Banner>
      )}
    </div>
  );
}

export function describe(a: Action) {
  return `${a.verb}${a.app ? ` ${a.app}` : ""}${a.env && a.verb !== "platform up" && a.verb !== "platform down" ? ` (${a.env})` : ""}`;
}

function RunningNow({ actions }: { actions: Actions }) {
  const { state, catalog } = useApp();
  const now = useNow();
  const running = state?.running ?? [];
  return (
    <Section title="Running now" testId="running-card">
      {!state ? (
        <p className="text-sm text-muted-foreground">Reading the state…</p>
      ) : running.length === 0 ? (
        <p data-testid="nothing-running" className="py-4 text-center text-sm text-muted-foreground">Nothing running</p>
      ) : (
        <div className="space-y-6">
          {running.map((r) => (
            <RunningApp key={`${r.id}-${r.env}`} app={r} now={now} catalogApp={catalog?.apps.find((a) => a.id === r.id)} actions={actions} />
          ))}
        </div>
      )}
    </Section>
  );
}

function RunningApp({ app, now, catalogApp, actions }: { app: RunningApp; now: number; catalogApp?: CatalogApp; actions: Actions }) {
  const { state } = useApp();
  const busy = !!state?.action;
  return (
    <div data-testid="running-app" data-app={app.id} data-env={app.env} className="space-y-3">
      <div className="flex flex-wrap items-center gap-2">
        <h3 className="font-semibold">{app.title}</h3>
        <span data-testid="running-summary" className="sr-only">{`${app.id} · ${app.env} · ${healthWord[app.health.status]}`}</span>
        <StatusBadge tone="info" testId="running-env">{app.env}</StatusBadge>
        <span title={app.health.detail}>
          <StatusBadge tone={healthTone[app.health.status]} testId="running-health">{healthWord[app.health.status]}</StatusBadge>
        </span>
        <span className="text-xs text-muted-foreground">up {since(app.since, now)}</span>
        <span className="text-xs text-muted-foreground" data-testid="running-memory">· {mib(app.memBytes)} in use</span>
        <div className="ml-auto flex gap-2">
          <a className="inline-flex" href={`#/logs/${app.id}/${app.env}`}>
            <Button size="sm" variant="outline" data-testid="running-logs"><ScrollText /> Logs</Button>
          </a>
          <Button size="sm" variant="outline" data-testid="running-stop" disabled={busy} onClick={() => actions.stop(app.id, app.env)}>
            <Square /> Stop
          </Button>
        </div>
      </div>
      <div className="flex flex-wrap gap-x-4 gap-y-1 text-sm">
        <LinkOut href={app.links.ui} testId="link-ui">Open UI <ExternalLink className="inline size-3" /></LinkOut>
        <LinkOut href={app.links.apiDocs} testId="link-api-docs">API docs</LinkOut>
        <LinkOut href={app.links.jaeger} testId="link-jaeger">Jaeger</LinkOut>
        {catalogApp?.lessonUrl && <LinkOut href={catalogApp.lessonUrl} testId="link-lesson">Lesson module</LinkOut>}
        {catalogApp?.docs.includes("DEPLOYMENT") && <a className="text-primary hover:underline" href={`#/docs/${app.id}/DEPLOYMENT`} data-testid="link-deployment">DEPLOYMENT.md</a>}
        <a className="text-primary hover:underline" href={`#/qa/${app.id}`} data-testid="link-qa-report">Latest QA report</a>
      </div>
      <table className="w-full text-sm" data-testid="parts">
        <thead className="text-left text-xs text-muted-foreground">
          <tr>
            <th className="py-1 pr-2 font-normal">{app.env === "local" ? "container" : "pod"}</th>
            <th className="py-1 pr-2 font-normal">state</th>
            <th className="py-1 pr-2 font-normal">health</th>
            <th className="py-1 pr-2 font-normal">restarts</th>
            <th className="py-1 font-normal">memory / limit</th>
          </tr>
        </thead>
        <tbody>
          {app.parts.map((p) => {
            const pct = p.memBytes && p.limitBytes ? Math.min(100, Math.round((p.memBytes / p.limitBytes) * 100)) : null;
            return (
              <tr key={p.name} className="border-t" data-testid="part-row">
                <td className="py-1 pr-2"><Mono>{p.name}</Mono></td>
                <td className="py-1 pr-2">{p.state}</td>
                <td className="py-1 pr-2">{p.health || "–"}</td>
                <td className="py-1 pr-2">{p.restarts ?? "–"}</td>
                <td className="py-1">
                  <div className="flex items-center gap-2">
                    <span className="w-28 font-mono text-xs" data-testid="part-memory">{mib(p.memBytes)} / {mib(p.limitBytes)}</span>
                    {pct != null && (
                      <span className="h-1.5 w-24 overflow-hidden rounded bg-muted" aria-label={`${pct}% of the limit`}>
                        <span className={`block h-full ${pct > 85 ? "bg-error" : pct > 70 ? "bg-warn" : "bg-ok"}`} style={{ width: `${pct}%` }} />
                      </span>
                    )}
                  </div>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

function PlatformCard({ actions }: { actions: Actions }) {
  const { state } = useApp();
  const k3d = state?.k3d;
  const busy = !!state?.action;
  const onK3d = (state?.running ?? []).some((r) => r.env === "k3d");
  return (
    <Section title="k3d platform" testId="platform-card">
      {!k3d ? (
        <p className="text-sm text-muted-foreground">…</p>
      ) : (
        <div className="space-y-3 text-sm">
          <div className="flex items-center gap-2">
            <span>Cluster <code className="font-mono">showcase</code></span>
            <StatusBadge tone={k3d.clusterRunning ? "ok" : k3d.cluster ? "warn" : "pending"} testId="cluster-status">
              {k3d.clusterRunning ? "Running" : k3d.cluster ? "Stopped" : "Not created"}
            </StatusBadge>
          </div>
          <ul className="space-y-1">
            {Object.entries(k3d.operators).map(([name, ok]) => (
              <li key={name} className="flex items-center justify-between">
                <code className="font-mono text-xs">{name}</code>
                <StatusBadge tone={ok ? "ok" : "pending"} testId={`operator-${name}`}>{ok ? "Deployed" : "Not installed"}</StatusBadge>
              </li>
            ))}
          </ul>
          <p className="text-xs text-muted-foreground">Node memory: {mib(k3d.nodeMemBytes)} of {mib(k3d.nodeLimitBytes)}</p>
          <div className="flex gap-2">
            {k3d.clusterRunning ? (
              <Tooltip>
                <TooltipTrigger asChild>
                  <span>
                    <Button size="sm" variant="outline" data-testid="platform-down" disabled={busy || onK3d} onClick={() => actions.platform(false)}>Stop cluster</Button>
                  </span>
                </TooltipTrigger>
                {onK3d && <TooltipContent>Stop the app on k3d first</TooltipContent>}
              </Tooltip>
            ) : (
              <Button size="sm" data-testid="platform-up" disabled={busy || !state?.docker} onClick={() => actions.platform(true)}>
                {k3d.cluster ? "Start cluster" : "Create cluster"}
              </Button>
            )}
          </div>
        </div>
      )}
    </Section>
  );
}

function statusTone(status: string) {
  return status === "done" ? "ok" : status === "blocked" ? "error" : status === "planned" ? "pending" : "info";
}

function CatalogTable({ actions }: { actions: Actions }) {
  const { catalog, catalogError, state } = useApp();
  const [rebuild, setRebuild] = useState<Record<string, boolean>>({});
  if (!catalog) {
    return (
      <Section title="Catalogue">
        {catalogError != null ? <ErrorText error={catalogError} testId="catalog-error" /> : "Reading catalog.yaml…"}
      </Section>
    );
  }
  const busy = !!state?.action;
  const docker = state?.docker ?? false;
  const runs = (id: string, env: Env) => (state?.running ?? []).some((r) => r.id === id && r.env === env);

  return (
    <Section title={`Catalogue (${catalog.apps.length} apps)`} testId="catalog">
      {catalogError != null && <ErrorText error={catalogError} testId="catalog-error" />}
      <div className="overflow-x-auto">
        <table className="w-full text-sm">
          <thead className="text-left text-xs text-muted-foreground">
            <tr>
              <th className="py-1.5 pr-3 font-normal">app</th>
              <th className="py-1.5 pr-3 font-normal">type</th>
              <th className="py-1.5 pr-3 font-normal">status</th>
              <th className="py-1.5 pr-3 font-normal">QA</th>
              <th className="py-1.5 pr-3 font-normal">local</th>
              <th className="py-1.5 pr-3 font-normal">k3d</th>
              <th className="py-1.5 font-normal">docs</th>
            </tr>
          </thead>
          <tbody>
            {catalog.apps.map((app) => {
              const build = rebuild[app.id] ?? !app.imagesPresent;
              const why = (env: Env) =>
                !(env === "local" ? app.canRunLocal : app.canRunK3d)
                  ? `no ${env === "local" ? "run.sh" : "deploy/k3d.sh"} yet: ${app.status}`
                  : !docker ? "Docker is not running" : busy ? "an action is running" : null;
              return (
                <tr key={app.id} className="border-t align-top" data-testid={`catalog-row-${app.id}`}>
                  <td className="py-2 pr-3">
                    <div className="font-medium">{app.title}</div>
                    <div className="flex flex-wrap items-center gap-x-2 text-xs text-muted-foreground">
                      <code className="font-mono">{app.id}</code>
                      {app.lessonUrl && (
                        <LinkOut href={app.lessonUrl} testId={`lesson-${app.id}`}>
                          <BookOpen className="inline size-3" /> {app.source}
                        </LinkOut>
                      )}
                    </div>
                    {app.localPath && <div className="mt-0.5 font-mono text-[11px] text-muted-foreground select-all" title="local path (copy it)">{app.localPath}</div>}
                    {(app.canRunLocal || app.canRunK3d) && (
                      <label className="mt-1 flex items-center gap-1 text-[11px] text-muted-foreground">
                        <Checkbox data-testid={`rebuild-${app.id}`} checked={build} onCheckedChange={(v) => setRebuild((r) => ({ ...r, [app.id]: v === true }))} />
                        Rebuild images{app.imagesPresent ? "" : " (none built yet)"}
                      </label>
                    )}
                  </td>
                  <td className="py-2 pr-3 text-xs">{app.type}</td>
                  <td className="py-2 pr-3"><StatusBadge tone={statusTone(app.status)} testId={`status-${app.id}`}>{app.status}</StatusBadge></td>
                  <td className="py-2 pr-3">
                    {app.qa?.badge ? (
                      <a href={`#/docs/${app.id}/QA`} title={app.qa.summary} data-testid={`qa-${app.id}`}>
                        <StatusBadge tone="ok">{app.qa.badge}{app.qa.date ? ` · ${app.qa.date}` : ""}</StatusBadge>
                      </a>
                    ) : (
                      <span className="text-xs text-muted-foreground">–</span>
                    )}
                  </td>
                  {(["local", "k3d"] as Env[]).map((env) => (
                    <td key={env} className="py-2 pr-3">
                      <div className="flex flex-col gap-1">
                        {runs(app.id, env) ? (
                          <Button size="xs" variant="outline" data-testid={`stop-${env}-${app.id}`} disabled={busy} onClick={() => actions.stop(app.id, env)}>
                            <Square /> Stop
                          </Button>
                        ) : (
                          <Tooltip>
                            <TooltipTrigger asChild>
                              <span className="inline-flex">
                                <Button size="xs" data-testid={`start-${env}-${app.id}`} disabled={why(env) !== null} onClick={() => actions.start(app.id, env, build)}>
                                  <Play /> Start
                                </Button>
                              </span>
                            </TooltipTrigger>
                            {why(env) && <TooltipContent>{why(env)}</TooltipContent>}
                          </Tooltip>
                        )}
                        {(env === "local" ? app.canRunLocal : app.canRunK3d) && (
                          <button type="button" className="text-left text-[11px] text-muted-foreground hover:text-error" data-testid={`reset-${env}-${app.id}`} disabled={busy} onClick={() => actions.reset(app.id, env)}>
                            Reset…
                          </button>
                        )}
                      </div>
                    </td>
                  ))}
                  <td className="py-2">
                    <div className="flex flex-col gap-0.5 text-xs">
                      {app.docs.map((d) => (
                        <a key={d} className="inline-flex items-center gap-1 text-primary hover:underline" href={`#/docs/${app.id}/${d}`} data-testid={`doc-${app.id}-${d}`}>
                          <FileText className="size-3" /> {d}
                        </a>
                      ))}
                    </div>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      <p className="mt-2 text-xs text-muted-foreground">
        "Rebuild images" builds the app's images before either Start (minutes); it starts unchecked when they exist.
      </p>
    </Section>
  );
}

function RecentActions() {
  const { setOpenAction } = useApp();
  const [actions, setActions] = useState<Action[]>([]);
  usePolling(async () => {
    try {
      setActions(await get<Action[]>("/api/actions", true));
    } catch {
      /* shown by the state banner */
    }
  }, 3000);
  if (actions.length === 0) return null;
  return (
    <Section title="Recent actions" testId="recent-actions">
      <table className="w-full text-sm">
        <tbody>
          {actions.map((a) => (
            <tr key={a.id} className="cursor-pointer border-t hover:bg-muted" data-testid="action-row" onClick={() => setOpenAction(a.id)}>
              <td className="py-1.5 pr-3 font-mono text-xs">
                <button type="button" className="underline-offset-2 hover:underline focus-visible:outline-2 focus-visible:outline-ring" aria-label={`show action ${a.id}`} data-testid="action-row-open" onClick={(e) => { e.stopPropagation(); setOpenAction(a.id); }}>
                  #{a.id}
                </button>
              </td>
              <td className="py-1.5 pr-3">{describe(a)}</td>
              <td className="py-1.5 pr-3"><Mono>{a.command}</Mono></td>
              <td className="py-1.5 pr-3"><StatusBadge tone={actionTone[a.state]}>{actionWord[a.state]}</StatusBadge></td>
              <td className="py-1.5 pr-3 text-xs">{a.exitCode != null ? `exit ${a.exitCode}` : ""}</td>
              <td className="py-1.5 text-xs">{duration(a.durationMs)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </Section>
  );
}
