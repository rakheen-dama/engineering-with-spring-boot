// What the dashboard's API returns (ApiController, StateService, Action).

export type Env = "local" | "k3d";

export interface Qa {
  summary: string;
  badge: string | null;
  date: string | null;
}

export interface CatalogApp {
  id: string;
  title: string;
  type: string;
  source: string;
  status: string;
  lessonUrl: string | null;
  localPath: string | null;
  canRunLocal: boolean;
  canRunK3d: boolean;
  imagesPresent: boolean;
  qa: Qa | null;
  docs: string[];
}

export interface CatalogView {
  repoUrl: string;
  apps: CatalogApp[];
}

export interface Health {
  status: "UP" | "DOWN" | "UNREACHABLE";
  detail: string;
}

export interface Part {
  name: string;
  service: string;
  state: string;
  health: string;
  restarts: number | null;
  memBytes: number | null;
  limitBytes: number | null;
}

export interface RunningApp {
  id: string;
  title: string;
  env: Env;
  health: Health;
  since: string | null;
  parts: Part[];
  memBytes: number | null;
  links: { ui: string; jaeger: string; apiDocs: string };
}

export interface Platform {
  cluster: boolean;
  clusterRunning: boolean;
  operators: Record<string, boolean>;
  nodeMemBytes: number | null;
  nodeLimitBytes: number | null;
}

export type ActionState = "running" | "succeeded" | "failed" | "timed-out" | "cancelled";

export interface OutputLine {
  n: number;
  text: string;
}

export interface Action {
  id: string;
  app: string | null;
  env: Env | null;
  verb: string;
  command: string;
  cwd: string;
  startedAt: string;
  endedAt: string | null;
  durationMs: number | null;
  state: ActionState;
  exitCode: number | null;
  cleanup: { commands: string[]; exitCode: number | null } | null;
  output: OutputLine[] | null;
  droppedLines: number | null;
}

export interface State {
  at: string;
  docker: boolean;
  dockerError: string | null;
  k3d: Platform;
  running: RunningApp[];
  violation: boolean;
  action: Action | null;
}

export interface CommandRun {
  command: string;
  exitCode: number | null;
  durationMs: number;
  timedOut: boolean;
}

export interface CommandEntry {
  id: number;
  at: string;
  kind: string;
  actionId: string | null;
  runs: CommandRun[];
}

export interface Meta {
  repo: string;
  path: string;
  kubeContext: string;
  healthPath: string;
}

export interface Problem {
  status: number;
  title: string;
  detail: string;
  running?: string[];
  runningAction?: Action;
}
