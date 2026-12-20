import { spawnSync } from "node:child_process";
import { JAEGER_URL } from "./env.ts";      // .ts: node runs the exploratory scripts without a bundler

// What only the outside can see: the databases, the containers' logs, Kafka and Jaeger. Locally through docker, on k3d
// (QA_ENV=k3d) through kubectl, which always names the cluster's context, never the current one.

export const APP = "payment-system";
export const DATABASES = ["payments", "vault", "reconciliation", "webhooks", "cardnetwork", "shop"] as const;
export type Database = (typeof DATABASES)[number];
export const CHANGE_TOPICS = ["payments.public.payment_intents", "payments.public.transactions"];
export const container = (service: string) => `showcase-${APP}-${service}-1`;

if (!["local", "k3d"].includes(process.env.QA_ENV ?? "local")) throw new Error(`QA_ENV is local or k3d, not ${process.env.QA_ENV}`);
const K3D = (process.env.QA_ENV ?? "local") === "k3d";
const CONTEXT = process.env.KUBE_CONTEXT ?? "k3d-showcase";

function run(command: string, args: string[], allowFailure = false): { out: string; err: string } {
  const result = spawnSync(command, args, { encoding: "utf8", maxBuffer: 1 << 29, stdio: ["ignore", "pipe", "pipe"] });
  if (result.error) throw result.error;
  if (result.status !== 0 && !allowFailure) throw new Error(`${command} ${args.slice(0, 8).join(" ")} ...: exit ${result.status}: ${result.stderr.slice(-500)}`);
  return { out: result.stdout, err: result.stderr };
}

const docker = (args: string[], allowFailure = false) => run("docker", args, allowFailure);
const kubectl = (args: string[], allowFailure = false) => run("kubectl", ["--context", CONTEXT, "-n", `showcase-${APP}`, ...args], allowFailure);

/** On k3d the vault's database is on a server of its own (deploy/helm/payment-system-data). One instance each. */
const postgres = (database: Database, command: string[]) =>
  K3D ? kubectl(["exec", `${database === "vault" ? "vault-pg" : "payments-pg"}-1`, "-c", "postgres", "--", ...command]) : docker(["exec", container("postgres"), ...command]);

/** As the database's administrator, in psql. Rows of columns, as text. */
export function sql(database: Database, query: string): string[][] {
  const { out } = postgres(database, ["psql", "-U", "postgres", "-d", database, "-X", "-q", "-A", "-t", "-F", "\t", "-v", "ON_ERROR_STOP=1", "-c", query]);
  return out.split("\n").filter(Boolean).map((line) => line.split("\t"));
}

/** Every row of every table, as text; bytea columns as hex. */
export const everyRow = (database: Database) => postgres(database, ["pg_dump", "-U", "postgres", "--data-only", "--inserts", database]).out;

/** Ids go into SQL as they are, so they must look like ids. */
export function checkedId(id: string): string {
  if (!/^[a-z]+_[0-9A-Za-z]+$/.test(id)) throw new Error(`not an id: ${id}`);
  return id;
}

/** On k3d: every container of every pod, as `pod/container`. */
export const containers = () =>
  K3D
    ? kubectl(["get", "pods", "-o", 'go-template={{range .items}}{{$pod := .metadata.name}}{{range .spec.containers}}{{$pod}}/{{.name}}{{"\\n"}}{{end}}{{end}}']).out.split("\n").filter(Boolean)
    : docker(["ps", "-a", "--filter", `label=com.docker.compose.project=showcase-${APP}`, "--format", "{{.Names}}"]).out.split("\n").filter(Boolean);

export function logs(name: string, since: Date): string {
  const [pod, of] = name.split("/");
  const { out, err } = K3D ? kubectl(["logs", pod, "-c", of, `--since-time=${since.toISOString()}`]) : docker(["logs", "--since", since.toISOString(), name]);
  return out + err;
}

/** One of Kafka's tools, inside its container. It would inherit the broker's 384 MB heap and could push it over its limit. */
function kafka(tool: string, args: string[], allowFailure = false) {
  const command = (address: string) => [`/opt/kafka/bin/${tool}`, "--bootstrap-server", address, ...args];
  return K3D
    ? kubectl(["exec", `${APP}-dual-role-0`, "-c", "kafka", "--", "env", "KAFKA_HEAP_OPTS=-Xmx128m", ...command("localhost:9092")], allowFailure)
    : docker(["exec", "-e", "KAFKA_HEAP_OPTS=-Xmx128m", container("kafka"), ...command("kafka:9092")], allowFailure);
}

/** Every key and value of a topic, from the beginning. It ends when nothing more has come for 10 s. */
export const everyRecord = (topic: string) =>
  kafka("kafka-console-consumer.sh", ["--topic", topic, "--from-beginning", "--timeout-ms", "10000", "--formatter-property", "print.key=true"], true).out;

export interface Offsets {
  partitions: number;
  lag: number;
  /** Partitions the group has no position on yet. */
  unknown: number;
}

/** Reads `kafka-consumer-groups.sh --describe`, by its header: the columns differ between versions. */
export function parseOffsets(output: string, topics: string[]): Offsets {
  let columns: string[] = [];
  const found: Offsets = { partitions: 0, lag: 0, unknown: 0 };
  for (const line of output.split("\n")) {
    const cells = line.trim().split(/\s+/);
    if (cells.includes("TOPIC") && cells.includes("LAG")) columns = cells;
    else if (columns.length && topics.includes(cells[columns.indexOf("TOPIC")])) {
      const lag = cells[columns.indexOf("LAG")];
      found.partitions++;
      if (/^\d+$/.test(lag)) found.lag += Number(lag);
      else found.unknown++;
    }
  }
  return found;
}

export const group = {
  offsets: (name: string) => parseOffsets(kafka("kafka-consumer-groups.sh", ["--describe", "--offsets", "--group", name]).out, CHANGE_TOPICS),
  /** Back to the start of both topics. Kafka refuses while the group has members, so stop the service first, cleanly. */
  rewind(name: string) {
    const { out, err } = kafka("kafka-consumer-groups.sh", ["--group", name, "--reset-offsets", "--to-earliest", ...CHANGE_TOPICS.flatMap((t) => ["--topic", t]), "--execute"], true);
    if (!CHANGE_TOPICS.every((t) => out.includes(t)) || /can only be reset if/i.test(out + err)) throw new Error(`the group wasn't rewound: ${(out + err).slice(-500)}`);
  },
};

export interface Span {
  service: string;
  name: string;
  attributes: Record<string, string>;
}

export interface Trace {
  text: string;
  spans: Span[];
}

const attributes = (list: { key: string; value: Record<string, unknown> }[] = []) =>
  Object.fromEntries(list.map((a) => [a.key, String(Object.values(a.value ?? {})[0] ?? "")]));

/** Jaeger's answer (/api/v3/traces/{id}): OTLP in a `result`. */
export function parseTrace(text: string): Trace {
  const spans = (JSON.parse(text).result?.resourceSpans ?? []).flatMap((r: any) =>
    (r.scopeSpans ?? []).flatMap((s: any) => (s.spans ?? []).map((span: any): Span => ({ service: attributes(r.resource?.attributes)["service.name"], name: span.name, attributes: attributes(span.attributes) }))));
  return { text, spans };
}

/** null while Jaeger doesn't have it: spans are exported a few seconds late. */
export async function trace(id: string): Promise<Trace | null> {
  const response = await fetch(`${JAEGER_URL}/api/v3/traces/${id}`);
  return response.ok ? parseTrace(await response.text()) : null;
}

export function traceIdOf(traceparent: string | undefined): string {
  const match = /^00-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}$/.exec(traceparent ?? "");
  if (!match) throw new Error(`not a traceparent: ${traceparent}`);
  return match[1];
}

/** The trace of the request that made an attempt; whoever settles it later goes on in it. */
export const attemptTraceId = (attempt: string) => traceIdOf(sql("payments", `SELECT traceparent FROM transactions WHERE id = '${checkedId(attempt)}'`)[0]?.[0]);
