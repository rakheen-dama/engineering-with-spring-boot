import { mkdirSync } from "node:fs";
import { expect, test } from "../support/fixtures";

// Pictures of every screen for the README (../docs/screens/), on the running app: Ada rides and shares, Ben looks. Not a journey.

const to = (name: string) => `${import.meta.dirname}/../../docs/screens/${name}.png`;

test("the screens, for the README", async ({ journey }) => {
  mkdirSync(`${import.meta.dirname}/../../docs/screens`, { recursive: true });
  const [phone, his] = [await journey.device("ada"), await journey.device("ben", { phone: false })];
  const id = await phone.start({ type: "RIDE", share: true });
  const stop = phone.rider.keepRiding();
  try {
    await expect(phone.app.by("distance")).not.toHaveAttribute("data-value", "0", { timeout: 20_000 });
    await phone.page.screenshot({ path: to("record") });
    await his.app.open("/follow/ada");
    await expect(his.app.by("marker")).toHaveAttribute("data-lat", /\d/, { timeout: 25_000 });
    await his.page.waitForTimeout(6000); // a line behind the marker
    await his.page.screenshot({ path: to("follow") });
  } finally {
    await stop();
  }
  await phone.press("finish");
  await journey.saved(phone, id, Date.now() + 15_000);
  await his.app.open("/feed");
  await expect(his.app.inFeed(id)).toBeVisible({ timeout: 15_000 });
  await his.page.screenshot({ path: to("feed") });
  await his.app.open(`/activities/ada/${id}`);
  await expect(his.app.by("route")).toHaveAttribute("data-kind", "full", { timeout: 10_000 });
  await (await his.app.behindTheScenes()).isVisible();
  await his.page.screenshot({ path: to("activity") });
  await his.app.open("/boards");
  await expect(his.app.by("board")).toHaveAttribute("data-state", "there", { timeout: 15_000 });
  await his.page.screenshot({ path: to("boards") });
  await his.app.open("/friends");
  await expect(his.app.by("friend-ada")).toBeVisible();
  await his.page.screenshot({ path: to("friends") });
});
