import { randomUUID } from "node:crypto";
import { DOOR_URL } from "./env.ts";
import { container, docker } from "./infra.ts";
import { raw } from "./raw.ts";
import { within } from "./wait.ts";

// The upload door's own log (contracts/media.md, "The edge"): one line for each part that came, whoever sent it.

export interface DoorLine {
  at: string;
  method: string;
  status: number;
  draft: string;
  part: string;
}
const lines = async (): Promise<DoorLine[]> => (await docker(["logs", container("edge")])).split("\n").filter((l) => l.startsWith("{") && l.includes('"upload-door"')).map((l) => JSON.parse(l));

/** Puts a line into the log that can be found again, so that "since then" depends on no clock. */
async function marked(): Promise<string> {
  const marker = randomUUID();
  const { status } = await raw(`${DOOR_URL}/halfstop/uploads/${marker}`);
  if (status !== 403) throw new Error(`the door answered ${status} to a GET`);
  return marker;
}
/** The parts of a draft that were sent from now on: `const since = await doorLog(); …; await since.parts(draft)`. */
export async function doorLog() {
  const from = await marked();
  return {
    parts: async (draft: string) => {
      const to = await marked();
      return within(10, "the door's log has both marks", async () => {
        const all = await lines();
        const [first, last] = [from, to].map((m) => all.findIndex((l) => l.draft === m));
        return first >= 0 && last > first && all.slice(first + 1, last).filter((l) => l.draft === draft && l.method === "PUT");
      });
    },
  };
}
