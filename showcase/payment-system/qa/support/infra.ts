import { execFileSync } from "node:child_process";

// Failure injection from outside the app (showcase/CLAUDE.md: no demo hooks in main code). Locally a service is a
// compose container (showcase-<app>-<service>-1); on k3d it is a Deployment in namespace showcase-<app>.

const env = process.env.QA_ENV ?? "local";
// On k3d every kubectl call names the cluster's context, never the current one (showcase/k3d).
const context = process.env.KUBE_CONTEXT ?? "k3d-showcase";

function run(cmd: string, args: string[]) {
  return execFileSync(cmd, args, { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] });
}

export function service(app: string, name: string) {
  const container = `showcase-${app}-${name}-1`;
  const namespace = `showcase-${app}`;
  /** On k3d: every running container of the service's pods, as its k3d node (a Docker container) and its containerd id. */
  const tasks = () =>
    run("kubectl", ["--context", context, "-n", namespace, "get", "pods", "-l", `app.kubernetes.io/name=${name}`,
      "-o", "jsonpath={range .items[*]}{.spec.nodeName} {.status.containerStatuses[0].containerID}{\"\\n\"}{end}"])
      .split("\n").filter((l) => l.includes("containerd://")).map((l) => l.trim().replace("containerd://", "").split(" "));
  const ctr = (node: string, ...args: string[]) => run("docker", ["exec", node, "ctr", "-n", "k8s.io", "task", ...args]);
  return {
    /** Stops it cleanly (SIGTERM, graceful shutdown). The services take up to 20 s; docker's own 10 s would cut them off. */
    stop(graceSeconds = 30) {
      if (env === "k3d") {
        run("kubectl", ["--context", context, "-n", namespace, "scale", `deployment/${name}`, "--replicas=0"]);
        // `docker stop` returns once the container has ended; `scale` returns at once, and the pod answers a little longer.
        run("kubectl", ["--context", context, "-n", namespace, "wait", "--for=delete", "pod", "-l", `app.kubernetes.io/name=${name}`, `--timeout=${graceSeconds + 30}s`]);
      } else run("docker", ["stop", "-t", String(graceSeconds), container]);
    },
    /** Kills it without warning (SIGKILL): no graceful shutdown, in-flight work is lost. */
    kill() {
      if (env === "k3d") {
        // `kubectl delete pod --force --grace-period=0` is not a SIGKILL: it removes the pod object, and the kubelet
        // still stops the container with SIGTERM, so graceful shutdown lets in-flight work finish (QA k3d run,
        // 2026-12-17, J5). Kill each container's task through containerd on its k3d node (a Docker container of the
        // same name), then scale to 0 so it stays down until start(), as `docker kill` does locally.
        for (const [node, id] of tasks()) ctr(node, "kill", "-s", "SIGKILL", id);
        run("kubectl", ["--context", context, "-n", namespace, "scale", `deployment/${name}`, "--replicas=0"]);
      } else run("docker", ["kill", container]);
    },
    start() {
      if (env === "k3d") run("kubectl", ["--context", context, "-n", namespace, "scale", `deployment/${name}`, "--replicas=1"]);
      else run("docker", ["start", container]);
    },
    /** Freezes it: its connections stay open and nothing answers. On k3d a liveness probe may replace it meanwhile. */
    pause() {
      if (env === "k3d") for (const [node, id] of tasks()) ctr(node, "pause", id);
      else run("docker", ["pause", container]);
    },
    unpause() {
      if (env === "k3d") for (const [node, id] of tasks().filter(([n, i]) => new RegExp(`^${i}\\s.*PAUSED`, "m").test(ctr(n, "ls")))) ctr(node, "resume", id);
      else run("docker", ["unpause", container]);
    },
  };
}
