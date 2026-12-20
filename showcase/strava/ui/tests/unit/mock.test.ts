import assert from "node:assert/strict";
import { test } from "node:test";
import { LiveStore } from "../../dev/liveStore.ts";
import { contract } from "./support.ts";

test("the mock's live sessions do what the vectors say", () => {
  for (const c of contract("vectors/live.json").cases) {
    const store = new LiveStore();
    let next = 0;
    for (const step of c.steps) {
      if (step.update) store.update("ada", step.update);
      else if (step.forget) store.sessions.clear();
      else if (step.poll) {
        const view = store.view("ada", step.poll.activity, step.poll.since === "previous" ? next : step.poll.since);
        if (step.answer === null || step.answer?.status === 404) {
          assert.equal(view, null, c.name);
          continue;
        }
        assert.ok(view, c.name);
        next = view.next;
        const { activityId, state, distanceMeters, movingSeconds, points } = view;
        assert.deepEqual({ activityId, state, distanceMeters, movingSeconds, seqs: points.seq }, step.answer, c.name);
      } else assert.fail(`what is ${JSON.stringify(step).slice(0, 80)}?`);
    }
  }
});
