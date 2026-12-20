import { existsSync, readFileSync } from "node:fs";
import path from "node:path";
import { execFileSync } from "node:child_process";

// Where the app is, and its generated secrets: from the environment, else from the .env that run.sh wrote, or on k3d
// (QA_ENV=k3d) from the cluster's Secrets, whose keys have the same names. A secret is used and never printed.

const K3D = (process.env.QA_ENV ?? "local") === "k3d";
export const BASE_URL = process.env.BASE_URL ?? (K3D ? "http://payment-system.localhost:38080" : "http://localhost:31100");
export const SHOP_URL = process.env.SHOP_URL ?? (K3D ? "http://demo-mugs.localhost:38080" : "http://127.0.0.1:31140");
export const JAEGER_URL = process.env.JAEGER_URL ?? (K3D ? "http://jaeger.localhost:38080" : "http://localhost:31130");

export function parseEnv(text: string): Record<string, string> {
  const values: Record<string, string> = {};
  for (const line of text.split("\n")) {
    const match = /^([A-Z][A-Z0-9_]*)=(.*)$/.exec(line.trim());
    if (match) values[match[1]] = match[2];
  }
  return values;
}

const file = path.resolve(import.meta.dirname, "../../.env");
let generated: Record<string, string> | undefined;

function fromCluster(): Record<string, string> {
  const context = process.env.KUBE_CONTEXT ?? "k3d-showcase";
  const list = JSON.parse(execFileSync("kubectl", ["--context", context, "-n", "showcase-payment-system", "get", "secrets", "-o", "json"], { encoding: "utf8" }));
  const ours = list.items.filter((s: any) => s.metadata.name.startsWith("copperbell-"));
  return Object.fromEntries(ours.flatMap((s: any) => Object.entries<string>(s.data ?? {}).map(([key, value]) => [key, Buffer.from(value, "base64").toString()])));
}

export function secret(name: string): string {
  if (process.env[name]) return process.env[name];
  generated ??= K3D ? fromCluster() : existsSync(file) ? parseEnv(readFileSync(file, "utf8")) : {};
  const value = generated[name];
  if (!value) throw new Error(`${name} is neither in the environment nor in ${K3D ? "the cluster's Secrets" : `${file} (run.sh up writes it)`}`);
  return value;
}

export type User = "demo" | "other" | "operator";
export const password = (user: User) => secret(`DASHBOARD_${user.toUpperCase()}_PASSWORD`);
