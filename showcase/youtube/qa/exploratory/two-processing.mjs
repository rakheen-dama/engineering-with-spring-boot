// Two processing-services that share the work volume: one starts while the other is in the middle of a clip, and then dies in the
// middle of the next. Not a journey.
//
//   node exploratory/two-processing.mjs
//
// The app must be up, and nothing else may be running. Puts the second one away again.
import { execFileSync } from "node:child_process";
import { api, docker, steps, until, uploadSixty } from "../load/app.mjs";

const app = `${import.meta.dirname}/../..`;
const scale = (n) => execFileSync("docker", ["compose", "-p", "showcase-youtube", "-f", `${app}/compose.yaml`, "--env-file", `${app}/.env`, "up", "-d", "--no-deps", "--no-recreate",
  "--scale", `processing-service=${n}`, "processing-service"], { stdio: "ignore" });
const [one, two] = [1, 2].map((n) => `showcase-youtube-processing-service-${n}`);
const folders = () => docker("exec", one, "sh", "-c", "ls -d /work/instance-* | wc -l; ls -d /work/instance-*/task-* 2>/dev/null | wc -l").split("\n").map((n) => Number(n));
const wrong = [];
const check = (ok, what, seen = "") => {
  console.log(`${ok ? "ok   " : "WRONG"} ${what}${seen === "" ? "" : `: ${seen}`}`);
  if (!ok) wrong.push(what);
};
const far = (clip, pieces) => until(`${pieces} pieces are done`, 90, async () => ((s) => s.pieces?.done >= pieces && s.pieces)(await steps(clip)));
const ready = async (clip) => {
  const ended = await until("the clip has ended", 240, async () => ((c) => ["ready", "refused"].includes(c.status) && c)(await api("GET", `/api/clips/${clip}`)));
  const { pieces } = ended.processing;
  return { status: ended.status, total: pieces.total, tries: pieces.tries };
};
// Which of them transcoded: by the time their containers have spent on it.
const cpu = (container) => Number(docker("exec", container, "sh", "-c", "grep ^usage_usec /sys/fs/cgroup/cpu.stat").split(" ")[1]) / 1e6;
const up = (container) => until(`${container} has started`, 60, async () => /Started ProcessingApplication/.test(docker("logs", container)));

try {
  const first = await uploadSixty();
  await far(first, 5);
  scale(2);
  await up(two);
  check(folders()[0] === 2, "each has a folder of its own", folders()[0]);
  const one_ = await ready(first);
  check(one_.status === "ready" && one_.tries === one_.total, "the clip that was under way lost no piece when the second one started", `${one_.status}, ${one_.tries} tries for ${one_.total}`);

  const before = [cpu(one), cpu(two)];
  const second = await uploadSixty();
  const half = await far(second, 10);
  const spent = [cpu(one), cpu(two)].map((c, i) => c - before[i]);
  check(spent.every((s) => s > 1), "both transcode", spent.map((s) => `${s.toFixed(1)} s of CPU`).join(" and "));
  docker("kill", two);
  console.log(`      the second one killed with ${half.done} of ${half.total} pieces done`);
  const two_ = await ready(second);
  check(two_.status === "ready" && two_.tries <= two_.total + 3, "the other one finishes the clip, with at most the three pieces done again that were running", `${two_.status}, ${two_.tries} tries for ${two_.total}`);

  docker("start", two);
  await until("the second one has started again", 60, async () => (docker("logs", two).match(/Started ProcessingApplication/g) ?? []).length === 2);
  const [instances, tasks] = folders();
  check(instances === 2 && tasks === 0, "its old folder is gone, and no file is left over", `${instances} folders, ${tasks} tasks`);
} finally {
  scale(1);
}
check((await api("GET", "/api/system/health")).status === "UP", "one again, and every service is ready");
process.exit(wrong.length ? 1 : 0);
