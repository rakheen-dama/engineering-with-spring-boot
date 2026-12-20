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
  return {
    /** Stops it cleanly (SIGTERM, graceful shutdown). */
    stop() {
      if (env === "k3d") {
        run("kubectl", ["--context", context, "-n", namespace, "scale", `deployment/${name}`, "--replicas=0"]);
        // `docker stop` returns once the container has ended; `scale` returns at once, and the pod answers a little longer.
        run("kubectl", ["--context", context, "-n", namespace, "wait", "--for=delete", "pod", "-l", `app.kubernetes.io/name=${name}`, "--timeout=60s"]);
      } else run("docker", ["stop", container]);
    },
    /** Kills it without warning (SIGKILL): no graceful shutdown, in-flight work is lost. */
    kill() {
      if (env === "k3d") {
        // `kubectl delete pod --force --grace-period=0` is not a SIGKILL: it removes the pod object, and the kubelet
        // still stops the container with SIGTERM, so graceful shutdown lets in-flight work finish (QA k3d run,
        // 2026-12-17, J5). Kill each container's task through containerd on its k3d node (a Docker container of the
        // same name), then scale to 0 so it stays down until start(), as `docker kill` does locally.
        const pods = run("kubectl", ["--context", context, "-n", namespace, "get", "pods", "-l", `app.kubernetes.io/name=${name}`,
          "-o", "jsonpath={range .items[*]}{.spec.nodeName} {.status.containerStatuses[0].containerID}{\"\\n\"}{end}"]);
        for (const line of pods.split("\n").filter((l) => l.includes("containerd://"))) {
          const [node, id] = line.trim().split(" ");
          run("docker", ["exec", node, "ctr", "-n", "k8s.io", "task", "kill", "-s", "SIGKILL", id.replace("containerd://", "")]);
        }
        run("kubectl", ["--context", context, "-n", namespace, "scale", `deployment/${name}`, "--replicas=0"]);
      } else run("docker", ["kill", container]);
    },
    start() {
      if (env === "k3d") run("kubectl", ["--context", context, "-n", namespace, "scale", `deployment/${name}`, "--replicas=1"]);
      else run("docker", ["start", container]);
    },
  };
}
