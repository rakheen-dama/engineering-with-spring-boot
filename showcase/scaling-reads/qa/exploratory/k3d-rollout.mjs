import { fileURLToPath } from "node:url";
import { kube, meanwhile, podsNow } from "./k3d.mjs";
import { cacheInUse, pause, report } from "./lib.mjs";
import { race } from "./race.mjs";

// k3d only: a rolling restart, an upgrade and its rollback while people read and change things through the Gateway. Nobody may get
// an older page, and nobody an answer that isn't the app's (a broken connection, or the Gateway's own 503).
//   QA_ENV=k3d node exploratory/k3d-rollout.mjs [pods=1]

const chart = fileURLToPath(new URL("../../deploy/helm/scaling-reads", import.meta.url));
const helm = (...args) => meanwhile("helm", "--kube-context", "k3d-showcase", "-n", "showcase-scaling-reads", ...args);
const revision = async () => JSON.parse(await helm("status", "scaling-reads", "-o", "json")).version;
const copies = Number(process.argv[2] ?? 1), was = await revision();
const names = async () => (await podsNow("app")).map((p) => p.metadata.name).sort().join(", ");

const under = async (label, what) => {
  await cacheInUse();
  const old = await names();
  const r = await race({ label, products: 6, writers: 2, readers: 5, writePause: 60, readPause: 15, gateway: true, during: async () => {
    await pause(2_000);
    await what();
    const end = Date.now() + 60_000;                                       // the old one goes on for a few seconds, 35 at most
    while ((await podsNow("app")).some((p) => p.metadata.deletionTimestamp)) {
      if (Date.now() > end) throw new Error("an old pod is still leaving after a minute");
      await pause(500);
    }
    await pause(3_000);
  } });
  const lost = [...Object.entries(r.reads), ...Object.entries(r.writes)].filter(([k]) => !/^(200|everywhere|in a few s|503 busy)$/.test(k));
  const now = await names();
  report([[`  ${label}: every answer is the app's`, lost.length === 0, lost.length ? JSON.stringify(Object.fromEntries(lost)) : "none lost"],
    ["  and the pods are others", now !== old, now]]);
};
const rolledOut = async () => {
  for (const end = Date.now() + 180_000; Date.now() < end; await pause(500)) {
    const { metadata, spec: { replicas }, status: s } = JSON.parse(await kube("get", "deployment/app", "-o", "json"));
    if (replicas === copies && s.observedGeneration >= metadata.generation && s.updatedReplicas === replicas && s.availableReplicas === replicas && s.replicas === replicas) return;
  }
  throw new Error(`no ${copies} new pod(s) within 3 minutes`);
};

try {
  // The number of pods through the release's own values: an upgrade and a rollback keep it then, and after `kubectl scale` Helm refuses both.
  await helm("upgrade", "scaling-reads", chart, "--reuse-values", "--force-conflicts", "--set", `services.app.replicas=${copies}`);
  await rolledOut();
  const before = await revision();
  await under("a rolling restart", async () => { await kube("rollout", "restart", "deployment/app"); await rolledOut(); });
  await under("an upgrade", async () => { await helm("upgrade", "scaling-reads", chart, "--reuse-values", "--set", "cache.ttl=61s"); await rolledOut(); });
  await under("its rollback", async () => { await helm("rollback", "scaling-reads", String(before)); await rolledOut(); });
} finally {
  await helm("rollback", "scaling-reads", String(was), "--force-conflicts");
  await kube("rollout", "status", "deployment/app", "--timeout=120s");
}
process.exit();
