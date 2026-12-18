import { expect, test } from "../support/fixtures";
import { actAs, OutsidePage, WalletPage } from "../support/page";
import { NO_FAULTS } from "../support/world";

// An impatient person on the real page: double clicks, reload and back in the middle of a payment, somebody else chosen in
// the middle, two tabs, odd amounts, long names, the keyboard, the dark theme. The books are checked after each (fixtures).

test("double clicks and Enter, Enter, Enter: one payment, one top-up, one cash-out", async ({ journey, world, openAs }) => {
  const [ada, ben] = await Promise.all([journey.person("Ada", 10_000), journey.person("Ben")]);
  const page = await openAs(ada), wallet = new WalletPage(page);
  await wallet.fillSend(ben.handle, "5.00");
  await page.getByTestId("send-amount").focus();
  for (let i = 0; i < 4; i++) await page.keyboard.press("Enter");
  await expect(page.getByTestId("send-said")).toBeVisible();
  await wallet.close();
  for (const kind of ["top-up", "cash-out"] as const) {
    await wallet.fillFunding(kind, "7.00");
    await page.getByTestId(`${kind}-submit`).click({ clickCount: 3 });
    await wallet.made(kind);
    await wallet.close();
  }
  await journey.nothingInProgress();
  expect(await ben.balance()).toBe(500);
  expect(await ada.balance()).toBe(10_000 - 500 + 700 - 700);
  expect((await ada.all("/api/cash-outs")).length).toBe(1);
  expect((await ada.all("/api/top-ups")).length).toBe(2);
});

test("reload and back in the middle of a payment, then Send again", async ({ journey, openAs }) => {
  const [ada, ben] = await Promise.all([journey.person("Ada", 10_000), journey.person("Ben")]);
  const page = await openAs(ada), wallet = new WalletPage(page);
  // The server gets the request; the answer is late, so that the page goes while it waits.
  await page.route("**/api/transfers", async (route) => { const r = await route.fetch(); await new Promise((d) => setTimeout(d, 1500)); await route.fulfill({ response: r }).catch(() => {}); });
  await wallet.send(ben.handle, "5.00", "reloaded");
  await page.waitForTimeout(300);
  await page.reload();
  await page.unroute("**/api/transfers");
  await page.getByTestId("send-open").click();
  await expect(page.getByTestId("send-unanswered")).toBeVisible();
  await expect(page.getByTestId("send-amount")).toHaveValue("5.00");
  await page.getByTestId("send-submit").click();
  await expect(page.getByTestId("send-said")).toContainText("not paid twice");
  await wallet.close();
  expect(await ben.balance()).toBe(500);

  await page.getByTestId("nav-money").click();
  await page.getByTestId("nav-wallet").click();
  await page.route("**/api/transfers", async (route) => { const r = await route.fetch(); await new Promise((d) => setTimeout(d, 1500)); await route.fulfill({ response: r }).catch(() => {}); });
  await wallet.send(ben.handle, "6.00", "went back");
  await page.waitForTimeout(300);
  await page.goBack();
  await expect.poll(() => ben.balance()).toBe(1100);
  await page.goForward();
  await wallet.has(8900);
  const dialog = page.getByRole("dialog");
  if (!(await dialog.isVisible())) await page.getByTestId("send-open").click();
  await expect(page.getByTestId("send-said"), "the answer isn't missed").toContainText("Paid at", { timeout: 5000 });
  await page.unroute("**/api/transfers");             // not before the answer: Playwright would send the request again
  await wallet.close();
  expect([await ada.balance(), await ben.balance()]).toEqual([8900, 1100]);
});

test("somebody else is chosen in the middle of a payment", async ({ journey, openAs }) => {
  const [ada, ben] = await Promise.all([journey.person("Ada", 10_000), journey.person("Ben", 1000)]);
  const page = await openAs(ada), wallet = new WalletPage(page);
  let release = () => {};
  const held = new Promise<void>((r) => (release = r));
  await page.route("**/api/transfers", async (route) => { const r = await route.fetch(); await held; await route.fulfill({ response: r }).catch(() => {}); });
  await wallet.send(ben.handle, "5.00");
  await expect.poll(() => ben.balance()).toBe(1500);
  await wallet.close();
  await actAs(page, ben);
  release();
  await page.unroute("**/api/transfers");
  await wallet.has(1500);
  await page.getByTestId("send-open").click();
  await expect(page.getByTestId("send-amount"), "Ben's form is empty").toHaveValue("");
  await expect(page.getByTestId("send-result")).toHaveCount(0);
  await wallet.close();
  await actAs(page, ada);
  await wallet.has(9500);
  expect((await ada.movements()).filter((m: any) => m.kind === "transfer")).toHaveLength(1);
});

test("two tabs of one person spend the same money", async ({ journey, openAs }) => {
  const [ada, ben] = await Promise.all([journey.person("Ada", 1000), journey.person("Ben")]);
  const first = await openAs(ada), second = await first.context().newPage();
  await second.goto("/");
  await actAs(second, ada);
  const [one, two] = [new WalletPage(first), new WalletPage(second)];
  await one.fillSend(ben.handle, "10.00");
  await two.fillFunding("cash-out", "10.00");
  await Promise.all([first.getByTestId("send-submit").click(), second.getByTestId("cash-out-submit").click()]);
  const refusals = [first.getByTestId("send-error"), second.getByTestId("cash-out-error")];
  await expect.poll(async () => (await Promise.all(refusals.map((r) => r.count()))).reduce((a, b) => a + b), { message: "one of the two is refused" }).toBe(1);
  for (const r of refusals) if (await r.count()) await expect(r).toContainText("You have 0.00");
  expect(await ada.balance()).toBe(0);
  await journey.nothingInProgress();
  expect((await ben.balance()) + (await ada.all("/api/cash-outs")).filter((c: any) => c.status === "paid").length * 1000).toBe(1000);
});

test("amounts that aren't, and some that are", async ({ journey, openAs }) => {
  const [ada, ben] = await Promise.all([journey.person("Ada", 10_000), journey.person("Ben")]);
  const page = await openAs(ada), wallet = new WalletPage(page);
  const sent: string[] = [];
  page.on("request", (r) => r.method() === "POST" && sent.push(r.postData() ?? ""));
  await wallet.fillSend(ben.handle, "1");
  for (const text of ["1,005.5", "0.001", "1e3", "1 000", "-5", "+5", "0", "0.00", "10000.01", "٣", "５", "0x10", "Infinity", "1.2.3", "£5", ".", "5-", " "]) {
    await page.getByTestId("send-amount").fill(text);
    await page.getByTestId("send-submit").click();
    await expect(page.getByTestId("send-amount"), text).toHaveAttribute("aria-invalid", "true");
  }
  expect(sent, "nothing was sent").toEqual([]);
  for (const [text, cents] of [["  2.5 ", 250], [".75", 75], ["3.", 0], ["007", 700], ["100.01", -1]] as const) {
    await page.getByTestId("send-amount").fill(text);
    await page.getByTestId("send-submit").click();
    if (cents === 0) { await expect(page.getByTestId("send-amount")).toHaveAttribute("aria-invalid", "true"); continue; }
    if (cents === -1) { await expect(page.getByTestId("send-error")).toContainText("You have 89.75"); break; }
    await expect(page.getByTestId("send-said")).toBeVisible();
    expect(JSON.parse(sent.at(-1)!).amount).toBe(cents);
    await wallet.close();
    await page.getByTestId("send-open").click();
    await page.getByTestId("send-to").fill(`@${ben.handle.toUpperCase()}`);
  }
  expect(await ben.balance()).toBe(250 + 75 + 700);
});

test("a name and a note as long as allowed, with markup, fit the page and a phone", async ({ journey, openAs, api }) => {
  const ada = await journey.person("Ada", 10_000);
  const handle = `h${Date.now().toString(36)}${"z".repeat(30)}`.slice(0, 30);
  expect((await api.post("/api/people", { data: { handle, name: `<b onclick=alert(1)>${"W".repeat(50)}</b>`, kind: "shop" } })).status()).toBe(201);
  const page = await openAs(ada), wallet = new WalletPage(page);
  const wide = () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await wallet.send(handle, "1.00", "N".repeat(80));
  await expect(page.getByTestId("send-said")).toBeVisible();
  const out: Record<string, number> = {};
  await page.setViewportSize({ width: 375, height: 800 });
  out["the answer"] = await wide();
  await wallet.close();
  out["the activity"] = await wide();
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.locator('[data-testid="movement-row"]').first().click();
  await expect(page.getByText("N".repeat(80)).first()).toBeVisible();
  out["the payment, wide"] = await wide();
  await page.setViewportSize({ width: 375, height: 800 });
  out["the payment, on a phone"] = await wide();
  await page.screenshot({ path: test.info().outputPath("long-phone.png") });
  await actAs(page, { handle });
  out["the shop's own wallet, on a phone"] = await wide();
  expect(Object.entries(out).filter(([, px]) => px > 0), "pixels that stick out").toEqual([]);
});

test("a name can't turn the handle beside it around", async ({ journey, openAs, api }) => {
  const ada = await journey.person("Ada", 10_000), handle = `shop-${Date.now().toString(36)}`;
  // U+202E, right-to-left override, never closed.
  const opened = await api.post("/api/people", { data: { handle, name: "Caf\u00e9 \u202E", kind: "shop" } });
  if (opened.status() === 400) return;                 // one way to mend it
  const page = await openAs(ada), wallet = new WalletPage(page);
  await wallet.send(handle, "1.00");
  await page.getByTestId("send-movement").click();
  const shown = page.getByText(handle).first();
  await expect(shown).toBeVisible();
  await page.screenshot({ path: test.info().outputPath("turned.png") });
  const leftToRight = await shown.evaluate((e, h) => {
    const walker = document.createTreeWalker(e, NodeFilter.SHOW_TEXT);
    for (let n = walker.nextNode(); n; n = walker.nextNode()) { const at = n.textContent!.indexOf(h); if (at < 0) continue; const x = (i: number) => { const r = document.createRange(); r.setStart(n!, at + i); r.setEnd(n!, at + i + 1); return r.getBoundingClientRect().left; }; return x(0) < x(h.length - 1); }
    return null;
  }, handle);
  expect(leftToRight, "the handle reads from left to right").toBe(true);
});

test("keyboard only, in the dark theme, while the bank is quiet", async ({ journey, world, openAs }) => {
  const ada = await journey.person("Ada", 5000);
  const page = await openAs(ada), wallet = new WalletPage(page), outside = new OutsidePage(page);
  await page.emulateMedia({ colorScheme: "dark" });
  await page.reload();
  await outside.open();
  await outside.set("quiet", true);
  await wallet.open();
  await page.getByTestId("cash-out-open").focus();
  await page.keyboard.press("Enter");
  await page.getByTestId("cash-out-amount").focus();
  await page.keyboard.type("20.00");
  await page.keyboard.press("Enter");
  const id = await wallet.made("cash-out");
  await expect(wallet.outcome).toContainText("on hold");
  await page.screenshot({ path: test.info().outputPath("dark-unconfirmed.png"), fullPage: true });
  await page.keyboard.press("Escape");
  await expect(page.getByTestId("cash-out-open"), "the focus is back").toBeFocused();
  await expect(wallet.onHold).toHaveAttribute("data-amount", "2000");
  await page.screenshot({ path: test.info().outputPath("dark-wallet.png"), fullPage: true });
  await world.set(NO_FAULTS);
  await expect(wallet.funding(id), "the page follows it by itself").toHaveAttribute("data-status", "paid", { timeout: 75_000 });
});
