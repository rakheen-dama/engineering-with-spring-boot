import { expect, test } from "@playwright/test";
import { Api } from "../support/api";
import { appLog, ledgerCheck, newEvent, openEvent, retries, sendCrowd, stats } from "../support/frontrow";

// ACCEPTANCE.md J4. Best available together.

test("J4 best available together", async ({ page, request }) => {
  const api = new Api(request);
  const event = await newEvent(api, "J4", 10, 20);

  await test.step("1. 60 groups of 4 for 200 seats", async () => {
    const before = await retries();
    const started = new Date();
    const told = await sendCrowd(page, event, { scenario: "groups", buyers: 60, quantity: 4 });
    expect(told).toMatchObject({ held: 50, soldOut: 10, error: 0 });

    const blocks = (await page.getByTestId("crowd-block").allTextContents()).map((t) => t.trim().split(/\s+/));
    expect(blocks).toHaveLength(50);
    for (const block of blocks) {
      const parts = block.map((label) => /^([A-Z]+)(\d+)$/.exec(label)!);
      expect(new Set(parts.map((p) => p[1])).size, `${block} in one row`).toBe(1);
      expect(parts.map((p) => Number(p[2]) - Number(parts[0][2])), `${block} adjacent`).toEqual([0, 1, 2, 3]);
    }
    expect(new Set(blocks.flat()).size, "no seat in two orders").toBe(200);

    expect(await retries(), "frontrow.retries").toBe(before);
    expect(appLog(started)).not.toMatch(/40P01|deadlock/i);
  });

  await test.step("2. alice asks for 2 together on a full event", async () => {
    await openEvent(page, event, "alice");
    await page.getByTestId("together").selectOption("2");
    await page.getByTestId("hold-best").click();
    await expect(page.getByTestId("refusal")).toHaveText("No 2 seats together are free");
    expect((await stats(api, event, "alice")).buyer).toMatchObject({ paid: 0, held: 0 });
  });

  await ledgerCheck(api, event);
});
