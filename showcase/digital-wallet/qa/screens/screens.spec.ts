import { expect, test, type APIRequestContext, type Page, type Request } from "@playwright/test";
import { actAs, BooksPage, openAccount, OutsidePage, WalletPage } from "../support/page";

const control = async (request: APIRequestContext, what: string, data: object = {}) => {
  const answer = await request.post(`/__mock/${what}`, { data });
  expect(answer.ok(), `${what}: ${answer.status()}`).toBe(true);
};
const ADA = { handle: "ada" };
const BEN = { handle: "ben" };
const CAFE = { handle: "chloes-cafe" };

async function as(page: Page, who: { handle: string } | "operator", path = "/") {
  await page.goto("/");
  await actAs(page, who);
  if (path !== "/") await page.goto(path);
  return new WalletPage(page);
}
/** The idempotency keys sent to a path, in order. */
function keysTo(page: Page, path: string): string[] {
  const keys: string[] = [];
  page.on("request", (r: Request) => r.method() === "POST" && new URL(r.url()).pathname === path && keys.push(r.headers()["idempotency-key"]));
  return keys;
}

let errors: string[];
test.beforeEach(async ({ page, request }) => {
  await control(request, "reset");
  errors = [];
  page.on("pageerror", (e) => errors.push(String(e)));
  page.on("console", (m) => /Content Security Policy/i.test(m.text()) && errors.push(m.text()));
});
test.afterEach(() => expect(errors, "no script error").toEqual([]));

test("who are you: choose somebody, open an account, or be the operator; each has their own screens", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByTestId("chooser")).toContainText("no sign-in");
  await expect(page.getByTestId("switcher-person")).toHaveCount(4);
  const nav = page.getByRole("navigation", { name: "screens" }).getByRole("link");
  await expect(nav).toHaveText(["Outside world"]);
  await actAs(page, ADA);
  await expect(nav).toHaveText(["Wallet", "Money in and out", "Outside world"]);
  await actAs(page, "operator");
  await expect(nav).toHaveText(["Books", "Outside world"]);
  await expect(page).toHaveURL("/books");
  await page.goto("/");
  await expect(page, "the operator has no wallet").toHaveURL("/books");

  await page.getByTestId("acting-as").click();
  await page.getByTestId("open-account").click();
  await page.getByTestId("open-handle").fill("Da!");
  await page.getByTestId("open-submit").click();
  await expect(page.getByTestId("open-handle-problem")).toContainText("3 to 30");
  await expect(page.getByTestId("open-name-problem")).toBeVisible();
  await page.getByTestId("open-handle").fill("ben");
  await page.getByTestId("open-name").fill("Another Ben");
  await page.getByTestId("open-submit").click();
  await expect(page.getByTestId("open-error")).toHaveAttribute("data-code", "handle-taken");
  await page.getByTestId("open-handle").fill("dan-1");
  await page.getByTestId("open-submit").click();
  await expect(page.getByTestId("acting-as")).toHaveAttribute("data-handle", "dan-1");
  await expect(page.getByTestId("balance")).toHaveText("0.00");
  await expect(page.getByTestId("activity-empty")).toBeVisible();
  await page.reload();
  await expect(page.getByTestId("acting-as"), "a reload keeps who you are").toHaveAttribute("data-handle", "dan-1");
});

test("a user id is nowhere on the page, in its address or in the request log", async ({ page }) => {
  await page.goto("/");
  const ids = ((await (await page.request.get("/api/switcher/people")).json()) as { items: { userId: string }[] }).items.map((p) => p.userId);
  await actAs(page, ADA);
  await page.getByTestId("behind-the-scenes-toggle").click();
  await page.getByLabel("include live refresh").check();
  await page.getByTestId("acting-as").click();
  await expect(page.getByTestId("switcher-person").first()).toBeVisible();
  const shown = (await page.content()) + page.url();
  expect(ids.length).toBeGreaterThan(0);
  for (const id of ids) expect(shown).not.toContain(id);
});

test("send money: the payee by name, one payment for a double click, both entries", async ({ page }) => {
  const wallet = await as(page, ADA);
  const keys = keysTo(page, "/api/transfers");
  const before = Number(await wallet.balance.getAttribute("data-amount"));
  await wallet.fillSend("@Ben", "5.00", "For lunch");
  await expect(page.getByTestId("payee")).toHaveText("Ben Okafor");
  await page.getByTestId("send-submit").dblclick();
  await expect(page.getByTestId("send-said")).toHaveText(/^Paid at \d\d:\d\d:\d\d\. It has arrived\.$/);
  expect(keys).toHaveLength(1);
  await wallet.has(before - 500);
  await expect(page.getByTestId("movement-row").first()).toContainText("You paid Ben Okafor");
  await expect(page.getByTestId("movement-row").first()).toContainText("“For lunch”");
  await page.getByTestId("send-movement").click();
  await expect(page).toHaveURL(/\/movements\/mv_/);
  await expect(page.getByTestId("entry")).toHaveText(["Ada Jansen−5.00", "Ben Okafor+5.00"]);
  await expect(page.getByTestId("entries-sum")).toHaveText("0.00");
  await page.reload();
  await expect(page.getByTestId("story-effect"), "its address works by itself").toHaveText("−5.00");
  await page.goBack();
  await wallet.send("ben", "1");
  await expect(page.getByTestId("send-said")).toBeVisible();
  expect(new Set(keys).size, "a new form has a new key").toBe(2);
});

test("a double click whose first click is answered at once doesn't close the result", async ({ page }) => {
  const wallet = await as(page, ADA);
  await wallet.fillSend("ben", "5.00");
  await page.route("**/api/transfers", async (route) => route.continue());
  const button = (await page.getByTestId("send-submit").boundingBox())!;
  await page.mouse.move(button.x + button.width / 2, button.y + button.height / 2);
  await page.mouse.down({ clickCount: 1 });
  await page.mouse.up({ clickCount: 1 });
  const done = page.getByTestId("send-close");
  await expect(done).toBeVisible();
  const at = (await done.boundingBox())!;
  await page.mouse.move(at.x + 5, at.y + 5);
  await page.mouse.down({ clickCount: 2 });
  await page.mouse.up({ clickCount: 2 });
  await expect(page.getByTestId("send-result")).toBeVisible();
  await done.click();
  await expect(page.getByTestId("send-result")).toHaveCount(0);
});

test("no answer: the form is locked, the same key goes again, and it says it was paid already", async ({ page, request }) => {
  const wallet = await as(page, ADA);
  const before = Number(await wallet.balance.getAttribute("data-amount"));
  const keys = keysTo(page, "/api/transfers");
  await control(request, "lose", { path: "/api/transfers" });
  await wallet.send("ben", "5.00");
  await expect(page.getByTestId("send-unanswered")).toHaveText("We didn't get an answer. Send again: it can't be paid twice.");
  await expect(page.getByTestId("send-amount")).not.toBeEditable();
  await expect(page.getByTestId("send-submit")).toHaveText("Send again");

  // Closing the form doesn't make it answered: the same payment is there when it opens again, on any screen's way back.
  await wallet.close();
  await wallet.has(before - 500);
  await expect(page.getByTestId("payment-left-open")).toContainText("It can't be paid twice");
  await page.getByTestId("nav-money").click();
  await wallet.open();
  await page.getByTestId("send-open").click();
  await expect(page.getByTestId("send-to")).toHaveValue("ben");
  await expect(page.getByTestId("send-amount")).toHaveValue("5.00");
  await page.getByTestId("send-submit").click();
  await expect(page.getByTestId("send-said")).toHaveText(/^Already paid at \d\d:\d\d:\d\d, not paid twice$/);
  expect(keys).toHaveLength(2);
  expect(keys[1]).toBe(keys[0]);
  await wallet.has(before - 500);
  await wallet.close();
  await expect(page.getByTestId("payment-left-open")).toHaveCount(0);
});

test("an answer that comes while the form is closed isn't missed, nor is a refusal", async ({ page, request }) => {
  const wallet = await as(page, ADA);
  const keys = keysTo(page, "/api/transfers");
  await control(request, "hold", { path: "/api/transfers", ms: 800 });
  await wallet.send("ben", "5.00");
  await wallet.close();
  await expect(page.getByTestId("payment-left-open")).toContainText("is being sent");
  await expect(page.getByTestId("payment-left-open")).toContainText("has been answered");
  await page.getByTestId("send-open").click();
  await expect(page.getByTestId("send-said"), "the result, not a new form").toContainText("Paid at");
  await wallet.close();
  await expect(page.getByTestId("payment-left-open")).toHaveCount(0);

  await wallet.send("ben", "900.00");
  await wallet.close();
  await expect(page.getByTestId("payment-left-open")).toContainText("was refused");
  await page.getByTestId("payment-resume").click();
  await expect(page.getByTestId("send-error")).toHaveAttribute("data-code", "insufficient-funds");
  await expect(page.getByTestId("send-amount")).toHaveValue("900.00");
  await wallet.close();
  await page.getByTestId("send-open").click();
  await expect(page.getByTestId("send-amount"), "once seen, the next one is new").toHaveValue("");
  expect(new Set(keys).size).toBe(2);
});

test("a reload doesn't lose the key of an unanswered payment; another person does", async ({ page, request }) => {
  const wallet = await as(page, ADA);
  const keys = keysTo(page, "/api/transfers");
  await control(request, "lose", { path: "/api/transfers" });
  await wallet.send("ben", "5.00", "for the cinema");
  await expect(page.getByTestId("send-unanswered")).toBeVisible();
  await page.reload();
  await expect(page.getByTestId("payment-left-open")).toContainText("We didn't get an answer to your payment of 5.00");
  await page.getByTestId("payment-resume").click();
  await expect(page.getByTestId("send-note")).toHaveValue("for the cinema");
  await page.getByTestId("send-submit").click();
  await expect(page.getByTestId("send-said")).toContainText("not paid twice");
  expect(keys[1]).toBe(keys[0]);
  await page.reload();
  await expect(wallet.balance).toBeVisible();
  await expect(page.getByTestId("payment-left-open"), "answered: nothing is left").toHaveCount(0);

  await control(request, "lose", { path: "/api/transfers" });
  await wallet.send("ben", "5.00", "for the cinema");
  await expect(page.getByTestId("send-unanswered")).toBeVisible();
  await wallet.close();
  await actAs(page, BEN);
  await expect(page.getByTestId("payment-left-open")).toHaveCount(0);
  expect(await page.evaluate(() => JSON.stringify({ ...sessionStorage, ...localStorage }))).not.toContain("cinema");
  await page.reload();
  await expect(wallet.balance).toBeVisible();
  await expect(page.getByTestId("payment-left-open")).toHaveCount(0);
});

for (const status of [500, 502, 503, 504]) {
  test(`${status} is no answer: the key stays; a refusal makes a new one`, async ({ page, request }) => {
    const wallet = await as(page, ADA);
    const keys = keysTo(page, "/api/transfers");
    await control(request, "fail", { path: "/api/transfers", status, code: status === 500 ? "unexpected" : status === 503 ? "database-unavailable" : "upstream-unavailable" });
    await wallet.send("ben", "900.00");
    await expect(page.getByTestId("send-unanswered")).toContainText("We didn't get an answer");
    await control(request, "fail", { path: "/api/transfers", status: null });
    await page.getByTestId("send-submit").click();
    await expect(page.getByTestId("send-error")).toHaveAttribute("data-code", "insufficient-funds");
    await expect(page.getByTestId("send-error-detail")).toHaveText(/^You have \d+\.\d\d$/);
    await page.getByTestId("send-amount").fill("1.00");
    await page.getByTestId("send-submit").click();
    await expect(page.getByTestId("send-result")).toBeVisible();
    expect(keys).toHaveLength(3);
    expect(keys[1]).toBe(keys[0]);
    expect(keys[2]).not.toBe(keys[0]);
  });
}

test("a refusal that isn't Pennywell's says nothing about the payment: the key stays", async ({ page }) => {
  const wallet = await as(page, ADA);
  const keys = keysTo(page, "/api/transfers");
  await page.route("**/api/transfers", (route) => route.fulfill({ status: 403, contentType: "text/html", body: "<h1>Forbidden</h1>" }), { times: 1 });
  await wallet.send("ben", "5.00");
  await expect(page.getByTestId("send-unanswered")).toContainText("We didn't get an answer");
  await page.getByTestId("send-submit").click();
  await expect(page.getByTestId("send-said")).toContainText("Paid at");
  expect(keys).toHaveLength(2);
  expect(keys[1]).toBe(keys[0]);
});

test("a cash-out's own page finds its entries without looking through the activity", async ({ page }) => {
  const wallet = await as(page, ADA);
  await wallet.fillFunding("cash-out", "10.00");
  await wallet.press("cash-out");
  await wallet.made("cash-out");
  const lists: string[] = [];
  await page.getByTestId("cash-out-story").click();
  page.on("request", (request) => new URL(request.url()).pathname === "/api/movements" && lists.push(request.url()));
  await page.reload();
  await expect(page.getByTestId("story-status")).toHaveText("paid", { timeout: 8000 });
  await expect(page.getByTestId("entry-amount")).toHaveCount(4);
  expect(lists).toEqual([]);
});

for (const [how, script] of [
  ["blocked", () => { for (const name of ["sessionStorage", "localStorage"]) Object.defineProperty(window, name, { get() { throw new DOMException("denied", "SecurityError"); } }); }],
  ["full", () => { Storage.prototype.setItem = () => { throw new DOMException("full", "QuotaExceededError"); }; }],
] as const) {
  test(`browser storage is ${how}: everything works, and the page says what it can't keep`, async ({ page, request }) => {
    await page.addInitScript(script);
    await page.goto("/");
    await expect(page.getByTestId("chooser")).toContainText("can't remember");
    await page.getByTestId("theme-toggle").click();
    const wallet = await as(page, ADA);
    const before = Number(await wallet.balance.getAttribute("data-amount"));
    const keys = keysTo(page, "/api/transfers");
    await control(request, "lose", { path: "/api/transfers" });
    await wallet.send("ben", "5.00");
    await expect(page.getByTestId("send-unanswered")).toContainText("We didn't get an answer");
    await expect(page.getByTestId("not-kept")).toContainText("Don't close or reload this page");
    await wallet.close();
    await page.getByTestId("send-open").click();
    await page.getByTestId("send-submit").click();
    await expect(page.getByTestId("send-said")).toContainText("not paid twice");
    expect(keys).toHaveLength(2);
    expect(keys[1]).toBe(keys[0]);
    await wallet.close();
    await wallet.has(before - 500);
    await actAs(page, BEN);
    await expect(wallet.balance).toBeVisible();
    await expect(page.getByTestId("payment-left-open")).toHaveCount(0);
  });
}

test("an account that is opened after its form was left doesn't become who is acting", async ({ page, request }) => {
  await as(page, ADA);
  await control(request, "hold", { path: "/api/people", ms: 700 });
  await page.getByTestId("acting-as").click();
  await page.getByTestId("open-account").click();
  await page.getByTestId("open-handle").fill("late-1");
  await page.getByTestId("open-name").fill("Late");
  const opened = page.waitForResponse((r) => r.url().endsWith("/api/people") && r.request().method() === "POST");
  await page.getByTestId("open-submit").click();
  await page.getByRole("button", { name: "Back" }).click();
  await page.getByTestId("open-account").click();
  await page.getByTestId("open-handle").fill("another");
  expect((await opened).status()).toBe(201);
  await (await opened).finished();
  await page.evaluate(() => new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r))));
  await expect(page.getByTestId("open-handle"), "the new form is untouched").toHaveValue("another");
  await page.keyboard.press("Escape");
  await expect(page.getByTestId("acting-as")).toHaveAttribute("data-handle", "ada");
});

test("a name of 80 characters without a blank stays on a phone's page", async ({ page, request }) => {
  const handle = "long-name";
  expect((await request.post("/api/people", { data: { handle, name: "W".repeat(80), kind: "shop" } })).status()).toBe(201);
  const wallet = await as(page, ADA);
  await page.setViewportSize({ width: 375, height: 800 });
  await wallet.send(handle, "1.00", "N".repeat(80));
  await page.getByTestId("send-movement").click();
  await expect(page.getByTestId("story-note")).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth), "pixels that stick out").toBe(0);
});

test("half an answer is a failed call behind the scenes too", async ({ page }) => {
  await page.route("**/api/movements?*", (route) => route.fulfill({ status: 200, contentType: "application/json", body: "{\"items\": [" }));
  await page.route("**/api/movements", (route) => route.fulfill({ status: 200, contentType: "application/json", body: "{\"items\": [" }));
  await as(page, ADA);
  await expect(page.getByTestId("activity-error")).toBeVisible();
  await page.getByTestId("behind-the-scenes-toggle").click();
  const row = page.getByTestId("request-log").locator("tr", { hasText: "/api/movements" }).first();
  await expect(row).toBeVisible();
  await expect(row).not.toContainText("200");
});

test("a run whose last look at the ledger failed says so, and doesn't say that it differs", async ({ page }) => {
  const at = new Date().toISOString();
  const told = { payments: 9, paid: 9, paidAmount: 9, repeated: 0, refused: 0, failed: 0, waiting: 0, givenUp: 0, retries: 4 };
  await page.route("**/api/demo/crowd/runs", (route) => route.fulfill({ json: { items: [1, 2].map((n) => ({ id: `run_${n}`, kind: "lunch_rush", state: "done", shop: "chloes-cafe", people: [], startedAt: at, firstPaymentAt: at, endedAt: at, error: null, told, ledger: null })) } }));
  await as(page, ADA, "/outside");
  await expect(page.getByTestId("crowd-ledger")).toContainText("couldn't be read");
  await expect(page.getByTestId("crowd")).not.toContainText("differs");
});

test("an amount that isn't one is refused with the reason, and nothing is sent", async ({ page }) => {
  const wallet = await as(page, ADA);
  const keys = [...["/api/transfers", "/api/top-ups", "/api/cash-outs"].map((p) => keysTo(page, p))];
  for (const [typed, reason] of [["", "Type an amount"], ["12.505", "We don't round"], ["12,50", "without a comma"], ["-3", "above zero"], ["0", "At least 0.01"], ["10000.01", "At most 10,000.00"], ["five", "Use digits"]]) {
    await wallet.fillSend("ben", typed);
    await page.getByTestId("send-submit").click();
    await expect(page.getByTestId("send-amount-problem")).toContainText(reason);
    await wallet.close();
  }
  await wallet.fillFunding("top-up", "0.99");
  await wallet.press("top-up");
  await expect(page.getByTestId("top-up-amount-problem")).toContainText("At least 1.00");
  expect(keys.flat()).toEqual([]);
  await page.getByTestId("top-up-amount").fill("8.29");
  const sent = page.waitForRequest("**/api/top-ups");
  await wallet.press("top-up");
  expect((await sent).postDataJSON().amount).toBe(829);
});

test("a top-up is pending at first, and the page follows it by itself", async ({ page }) => {
  const wallet = await as(page, ADA);
  const before = Number(await wallet.balance.getAttribute("data-amount"));
  await wallet.fillFunding("top-up", "100.00");
  await wallet.press("top-up");
  const id = await wallet.made("top-up");
  await expect(page.getByTestId("outcome-status")).toHaveText("pending");
  await wallet.has(before);
  await expect(wallet.funding(id)).toContainText("added to your wallet once it does");
  await expect(page.getByTestId("outcome-status")).toHaveText("credited", { timeout: 8000 });
  await wallet.has(before + 10_000);
  await expect(page.getByTestId("movement-row").first()).toContainText("Top-up");
  await page.getByTestId("top-up-story").click();
  await expect(page.getByTestId("step")).toHaveText([/^requested/, /^charged/, /^credited/]);
  await expect(page.getByTestId("learned-by")).toHaveAttribute("data-learned-by", "event");
  await expect(page.getByTestId("entry")).toHaveText(["Money from cards−100.00", "Ada Jansen+100.00"]);
});

test("a declined card, and a sum the network got wrong", async ({ page, request }) => {
  await control(request, "settle-after", { ms: 300 });
  const wallet = await as(page, ADA);
  await page.getByTestId("link-open").click();
  await page.getByTestId("link-test-card-declined").check();
  await page.getByTestId("link-submit").click();
  await expect(page.getByTestId("toast")).toContainText("0002 is linked");
  await expect(page.getByTestId("link-form")).toHaveCount(0);
  await page.getByTestId("top-up-open").click();
  await page.getByTestId("top-up-method").selectOption({ label: "Visa •••• 0002" });
  await page.getByTestId("top-up-amount").fill("50");
  await wallet.press("top-up");
  await expect(page.getByTestId("outcome-status")).toHaveText("declined");
  await expect(page.getByTestId("outcome-explained")).toContainText("card declined");
  await wallet.close();

  await request.put("/api/demo/network/faults", { data: { overchargeNextCard: true } });
  await wallet.fillFunding("top-up", "10.00");
  await wallet.press("top-up");
  await expect(page.getByTestId("outcome-explained")).toContainText("We're looking into it");
  const id = await wallet.made("top-up");
  await wallet.close();
  await actAs(page, "operator");
  await expect(page.locator(`[data-testid="needs-person-row"][data-reference="${id}"]`)).toContainText("11.00");
  await page.getByTestId("check-now").click();
  await expect(page.getByTestId("question-network")).toHaveAttribute("data-answer", "yes");
  await expect(page.getByTestId("unexplained")).toHaveText("0.00");
  await expect(page.getByTestId("difference")).toHaveAttribute("data-why", "needs_person");
});

test("a cash-out while the bank is quiet: on hold, unconfirmed, then paid by lookup", async ({ page, request }) => {
  await control(request, "settle-after", { ms: 600 });
  await as(page, ADA);
  const outside = new OutsidePage(page);
  await outside.open();
  await outside.set("quiet", true);
  const wallet = new WalletPage(page);
  await wallet.open();
  const before = Number(await wallet.balance.getAttribute("data-amount"));
  await wallet.fillFunding("cash-out", "20.00");
  await wallet.press("cash-out");
  const id = await wallet.made("cash-out");
  await expect(page.getByTestId("outcome-status")).toHaveText("unconfirmed");
  await expect(page.getByTestId("outcome-explained")).toContainText("20.00 is on hold, we're asking the bank");
  await expect(page.getByTestId("outcome").getByTestId("next-question")).toContainText(/again at \d\d:\d\d:\d\d|asking the network now/);
  await wallet.has(before - 2000);
  await expect(wallet.onHold).toHaveText("20.00");
  await page.getByTestId("cash-out-story").click();
  await expect(page.getByTestId("step")).toHaveText([/^requested/, /^on hold/, /^unconfirmed/]);
  await expect(page.getByTestId("step-ahead")).toHaveText([/^paid/]);
  await expect.poll(async () => (await (await request.get(`/api/demo/network/records?reference=${id}`)).json()).events[0]?.state).toBe("lost");
  await request.put("/api/demo/network/faults", { data: { quiet: false } });
  await expect(page.getByTestId("story-status")).toHaveText("paid", { timeout: 8000 });
  await expect(page.getByTestId("learned-by")).toHaveAttribute("data-learned-by", "lookup");
  await expect(page.getByTestId("movement-entries")).toHaveCount(2);

  await outside.open();
  await outside.show(id);
  await expect(outside.record("event", id)).toHaveAttribute("data-state", "lost");
  await outside.sendLostEvents();
  await expect(outside.record("event", id)).toHaveAttribute("data-state", "delivered");
  await outside.record("payout", id).getByTestId("send-back").click();
  await expect(outside.record("payout", id)).toHaveAttribute("data-status", "returned");
  await page.getByTestId("nav-money").click();
  await page.locator(`[data-testid="funding-row"][data-id="${id}"]`).getByRole("link").click();
  await expect(page.getByTestId("story-status")).toHaveText("returned by the bank", { timeout: 8000 });
  await expect(page.getByTestId("movement-entries")).toHaveCount(3);
});

test("nothing of one person is left for the next, nor on its way", async ({ page, request }) => {
  const wallet = await as(page, ADA);
  await wallet.send("ben", "1.23", "a secret note");
  await page.getByTestId("send-movement").click();
  await expect(page.getByTestId("story-note")).toHaveText("a secret note");
  const adas = new URL(page.url()).pathname;
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("request-log")).toContainText(adas);
  await expect(page.getByTestId("fact-locked")).toHaveCount(0); // the form's, and it is gone
  // Ada's balance and a payment of hers are on their way when Chloe's Café takes over.
  await wallet.open();
  await control(request, "hold", { path: "/api/wallet", ms: 1500 });
  await control(request, "hold", { path: "/api/transfers", ms: 1500 });
  await page.getByTestId("wallet-refresh").click();
  await wallet.send("ben", "1.00");
  await expect(page.getByTestId("send-submit")).toHaveText("Sending…");
  await wallet.close();
  await expect(page.getByTestId("payment-left-open")).toContainText("is being sent");
  await control(request, "hold", { path: "/api/wallet", ms: 0 });
  const canceled: string[] = [];
  page.on("requestfailed", (r) => canceled.push(new URL(r.url()).pathname));
  await actAs(page, CAFE);
  await expect(page).toHaveURL("/");
  await expect(page.getByTestId("wallet")).toHaveAttribute("data-handle", CAFE.handle);
  const shops = await wallet.balance.textContent();
  expect(canceled).toContain("/api/transfers");
  await expect(page.getByTestId("payment-left-open")).toHaveCount(0);
  await expect(page.getByTestId("behind-the-scenes-toggle")).toHaveAttribute("aria-expanded", "false");
  await page.getByTestId("behind-the-scenes-toggle").click();
  await page.getByLabel("include live refresh").check();
  await expect(page.getByTestId("request-log")).not.toContainText(adas);
  await new Promise((r) => setTimeout(r, 1800)); // longer than Ada's answers are held
  await expect(wallet.balance).toHaveText(shops!);
  await expect(page.locator("body")).not.toContainText("a secret note");
  await page.goto(adas);
  await expect(page.getByTestId("story-error")).toContainText("404");
  expect(await page.evaluate(() => JSON.stringify({ ...sessionStorage, ...localStorage }))).not.toContain("Ada");
});

test("a person who is gone leads back to the choice", async ({ page, request }) => {
  await as(page, ADA);
  await expect(page.getByTestId("balance")).toBeVisible();
  await control(request, "forget", { handle: "ada" });
  await page.getByTestId("wallet-refresh").click();
  await expect(page.getByTestId("person-gone")).toBeVisible();
  await expect(page.getByTestId("balance")).toHaveCount(0);
  await actAs(page, BEN);
  await expect(page.getByTestId("balance")).toBeVisible();
});

test("the bell: what came, read or not; away, it says so and the rest goes on", async ({ page, request }) => {
  const wallet = await as(page, ADA);
  await expect(page.getByTestId("bell")).toHaveAttribute("data-service", "ok");
  await page.getByTestId("bell").click();
  await expect(page.getByTestId("notification").first()).toContainText("paid you");
  if (await page.getByTestId("bell-mark-read").isVisible()) await page.getByTestId("bell-mark-read").click();
  await expect(page.getByTestId("bell")).toHaveAttribute("data-unread", "0");
  await page.getByTestId("notification").first().click();
  await expect(page.getByTestId("story")).toBeVisible();

  await control(request, "fail", { path: "/api/notifications", status: 502, code: "upstream-unavailable", service: "notification-service" });
  await wallet.open();
  await wallet.send("ben", "1.00");
  await expect(page.getByTestId("send-result")).toBeVisible();
  await wallet.close();
  await expect(page.getByTestId("bell")).toHaveAttribute("data-service", "unavailable");
  await expect(page.getByTestId("bell")).toContainText("unavailable");
  await expect(page.getByRole("alert")).toHaveCount(0);
  await page.getByTestId("bell").click();
  await expect(page.getByTestId("bell-away")).toContainText("payments go on");
  await page.keyboard.press("Escape");
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("request-log")).not.toContainText("/api/notifications");
  await control(request, "fail", { path: "/api/notifications", status: null });
  await expect(page.getByTestId("bell")).toHaveAttribute("data-service", "ok", { timeout: 8000 });
});

test("a quiet screen asks nothing; after a payment it looks for what follows, then stops", async ({ page }) => {
  await page.clock.install();
  const wallet = await as(page, ADA);
  await expect(page.getByTestId("movement-row").first()).toBeVisible();
  await expect(page.getByTestId("funding-row").first()).toBeVisible();
  await expect(page.getByTestId("system-health")).toHaveText("all services up");
  const asked: string[] = [];
  page.on("request", (r) => asked.push(new URL(r.url()).pathname));
  await page.clock.runFor(20_000); // health alone is asked again, after 30 s
  expect(asked).toEqual([]);
  await wallet.send("ben", "1.00");
  await expect(page.getByTestId("send-result")).toBeVisible();
  await wallet.close();
  for (let i = 0; i < 20; i++) {
    await page.clock.runFor(1000);
    await page.waitForLoadState("networkidle");
  }
  expect(asked.filter((p) => p === "/api/notifications").length).toBeGreaterThan(2);
  asked.length = 0;
  await page.clock.runFor(20_000);
  expect(asked.filter((p) => p !== "/api/system/health")).toEqual([]);
});

test("one service down costs its own part of the screen, and it recovers by itself", async ({ page, request }) => {
  const down = { status: 502, code: "upstream-unavailable", service: "funding-service" };
  for (const path of ["/api/top-ups", "/api/cash-outs", "/api/payment-methods"]) await control(request, "fail", { path, ...down });
  const wallet = await as(page, ADA);
  await expect(page.getByTestId("latest-error")).toContainText("funding-service");
  await expect(page.getByTestId("system-health")).toContainText("funding-service down");
  await expect(wallet.balance).toBeVisible();
  await wallet.send("ben", "1.00");
  await expect(page.getByTestId("send-result")).toBeVisible();
  await wallet.close();
  for (const path of ["/api/top-ups", "/api/cash-outs", "/api/payment-methods"]) await control(request, "fail", { path, status: null });
  await expect(page.getByTestId("latest-error")).toHaveCount(0, { timeout: 8000 });
  await expect(page.getByTestId("funding-row").first()).toBeVisible();
});

test("activity in pages, and somebody else's address is a 404, the books a 403", async ({ page }) => {
  await as(page, ADA);
  await expect(page.getByTestId("movement-row")).toHaveCount(25);
  await page.getByTestId("activity-next").click();
  await expect(page.getByTestId("activity-page")).toHaveText("page 2");
  await expect(page.getByTestId("movement-row").last()).toContainText("Top-up");
  await page.getByTestId("movement-row").last().click();
  await expect(page.getByTestId("story-status")).toHaveText("credited");
  const adas = page.url();
  await actAs(page, BEN);
  await page.goto(adas);
  await expect(page.getByTestId("story-error")).toContainText("404");
  await page.goto("/books");
  await expect(page.getByTestId("books-error")).toContainText("403");
  await expect(page.getByTestId("check-now")).toHaveCount(0);
  await page.goto("/no/such/page");
  await expect(page.getByTestId("nowhere")).toBeVisible();
});

test("Books: three questions with their answers; check now", async ({ page, request }) => {
  await as(page, "operator");
  const books = new BooksPage(page);
  await expect(books.answer("ledger")).toContainText("Not checked yet");
  const found = await books.checkNow(async () => Date.now());
  expect(found).toEqual({ outOfBalance: 0, differing: 0, total: 0, onHold: { ledger: 0, cashOuts: 0 }, unexplained: 0 });
  for (const question of ["ledger", "on-hold", "network"] as const) await expect(books.answer(question)).toHaveAttribute("data-answer", "yes");
  await expect(page.getByTestId("own-accounts")).toContainText("Money from cards−200.00");
  await control(request, "books", { unexplained: 700 });
  expect((await books.checkNow(async () => Date.now())).unexplained).toBe(700);
  await expect(books.answer("network")).toHaveAttribute("data-answer", "no");
  await expect(page.locator('[data-testid="difference"][data-why="unexplained"]')).toContainText("7.00");
});

test("Books: a check under way is waited for; one service down leaves the other's answer", async ({ page }) => {
  await as(page, "operator");
  const books = new BooksPage(page);
  await books.checkNow(async () => Date.now());
  // The next press finds another check running: it ends (the mock's POST goes through), but this page only hears 409.
  let late = false;
  await page.route("**/api/books/ledger", async (route) => {
    if (route.request().method() !== "POST") return route.continue();
    setTimeout(() => void route.request().frame().page().request.post("/api/books/ledger", { headers: { "X-Acting-As": "operator" } }).then(() => (late = true)), 1000);
    return route.fulfill({ status: 409, contentType: "application/problem+json", body: JSON.stringify({ title: "Conflict", status: 409, detail: "running", code: "check-running" }) });
  });
  await page.route("**/api/books/network", (route) => (route.request().method() === "POST" ? route.fulfill({ status: 503, contentType: "application/problem+json", body: JSON.stringify({ title: "Service Unavailable", status: 503, detail: "The payment network doesn't answer.", code: "network-unavailable" }) }) : route.continue()));
  await page.getByTestId("check-now").click();
  await expect(page.getByTestId("ledger-check-error")).toContainText("being checked already");
  await expect(page.getByTestId("network-check-error")).toHaveAttribute("data-code", "network-unavailable");
  await expect(books.answer("ledger")).toHaveAttribute("data-check-id", "2", { timeout: 6000 });
  expect(late).toBe(true);
  await expect(books.answer("network")).toHaveAttribute("data-check-id", "1");
});

test("Outside world: for anyone, with the crowd's tally next to the ledger", async ({ page }) => {
  await page.goto("/outside");
  const outside = new OutsidePage(page);
  await expect(page.getByTestId("outside-banner")).toBeVisible();
  for (const fault of ["quiet", "loseNextEvent", "repeatNextEvent", "failNextPayout", "overchargeNextCard"] as const) {
    await outside.set(fault, true);
    await outside.set(fault, false);
  }
  await page.getByTestId("rush-start").click();
  await expect(page.getByTestId("rush-shop-problem")).toBeVisible();
  await page.getByTestId("rush-shop").fill("ada");
  await page.getByTestId("rush-start").click();
  await expect(page.getByTestId("crowd-error")).toContainText("is not a shop");
  await page.getByTestId("rush-shop").fill("chloes-cafe");
  await page.getByTestId("rush-start").click();
  const run = page.getByTestId("crowd-run");
  await expect(run).toHaveAttribute("data-state", "done", { timeout: 10_000 });
  await expect(page.getByTestId("told-paid")).toHaveText("200");
  await expect(page.getByTestId("ledger-received")).toHaveText("2.00");
  await expect(page.getByTestId("crowd-ledger")).toHaveAttribute("data-agrees", "true");
  await page.getByTestId("back-one").fill("ada");
  await page.getByTestId("back-two").fill("ben");
  await page.getByTestId("back-start").click();
  await expect(run).toContainText("@ada and @ben");
  await expect(run).toHaveAttribute("data-state", "done", { timeout: 10_000 });
  await expect(page.getByTestId("ledger-received")).toHaveText("0.00");
});

test("behind the scenes: the outbox, the facts of an answer, trace links", async ({ page, request }) => {
  const wallet = await as(page, ADA);
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("outbox")).toHaveAttribute("data-waiting", "0");
  await control(request, "kafka", { down: true });
  await wallet.send("chloes-cafe", "2.00");
  await expect(page.getByTestId("outbox")).toHaveAttribute("data-waiting", "1");
  await expect(page.getByTestId("fact-outbox")).toContainText("1 waiting in the outbox");
  await expect(page.getByTestId("fact-locked")).toContainText("2 entries, sum 0");
  await expect(page.getByTestId("fact-part")).toContainText("part 5 of 8");
  await expect(page.getByTestId("request-log-row").filter({ hasText: "/api/transfers" }).getByTestId("trace-link")).toHaveAttribute("href", /localhost:31130\/trace\/[0-9a-f]{32}$/);
});

test("keyboard only: choose somebody, pay, read the bell, open the panel", async ({ page }) => {
  await page.goto("/");
  const tabTo = async (testId: string) => {
    for (let i = 0; i < 80; i++) {
      await page.keyboard.press("Tab");
      if (await page.evaluate((id) => document.activeElement?.getAttribute("data-testid") === id, testId)) return;
    }
    throw new Error(`${testId} can't be reached with Tab`);
  };
  await expect(page.getByTestId("switcher-person").first()).toBeVisible();
  await tabTo("switcher-search");
  await page.keyboard.type("ada");
  await expect(page.getByTestId("switcher-person")).toHaveCount(1);
  await tabTo("switcher-person");
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("balance")).toBeVisible();
  await tabTo("send-open");
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("send-to")).toBeFocused();
  await page.keyboard.type("ben");
  await page.keyboard.press("Tab");
  await page.keyboard.type("1.00");
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("send-result")).toBeVisible();
  await tabTo("send-close");
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("send-open"), "the focus comes back").toBeFocused();
  await tabTo("movement-row");
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("story")).toBeVisible();
  await tabTo("bell");
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("notification").first()).toBeVisible();
  await page.keyboard.press("Escape");
  await tabTo("behind-the-scenes-toggle");
  await page.keyboard.press("Space");
  await expect(page.getByTestId("request-log")).toBeVisible();
});

for (const theme of ["light", "dark"] as const) {
  test(`${theme} theme: every text has a contrast of at least 4.5:1, every field a name, and it fits a phone`, async ({ page, request }) => {
    test.setTimeout(60_000);
    await control(request, "settle-after", { ms: 100 });
    await page.addInitScript((t) => localStorage.setItem("theme", t), theme);
    const look = async (name: string) => {
      await page.waitForFunction(() => document.getAnimations().every((a) => a.playState !== "running"));
      expect(await problems(page), name).toEqual([]);
      await page.screenshot({ path: test.info().outputPath(`${name}-${theme}.png`), fullPage: true });
      await page.setViewportSize({ width: 390, height: 844 });
      expect(await page.evaluate(() => document.documentElement.scrollWidth), `${name} on a phone`).toBeLessThanOrEqual(390);
      for (const dialog of await page.getByRole("dialog").all()) expect(await dialog.evaluate((d) => d.scrollWidth - d.clientWidth), `${name}, the form on a phone`).toBeLessThanOrEqual(0);
      await page.screenshot({ path: test.info().outputPath(`${name}-${theme}-phone.png`) });
      await page.setViewportSize({ width: 1440, height: 900 });
    };
    await page.goto("/");
    await expect(page.getByTestId("switcher-person").first()).toBeVisible();
    await look("chooser");
    const wallet = new WalletPage(page);
    await openAccount(page, { handle: "eve-with-a-very-long-handle-30", name: `Eve ${"Longname".repeat(9)}`, kind: "person" });
    await actAs(page, ADA);
    await page.getByTestId("behind-the-scenes-toggle").click();
    await request.put("/api/demo/network/faults", { data: { overchargeNextCard: true } });
    await wallet.fillFunding("top-up", "10.00");
    await wallet.press("top-up");
    await expect(page.getByTestId("outcome-status")).toHaveText("being looked into");
    await look("top-up-result");
    await wallet.close();
    await request.put("/api/demo/network/faults", { data: { failNextPayout: true } });
    await wallet.fillFunding("cash-out", "3.00");
    await wallet.press("cash-out");
    await expect(page.getByTestId("outcome-status")).toHaveText("given back");
    await wallet.close();
    await control(request, "settle-after", { ms: 60_000 });
    await request.put("/api/demo/network/faults", { data: { quiet: true } });
    await wallet.fillFunding("cash-out", "20.00");
    await wallet.press("cash-out");
    const quiet = await wallet.made("cash-out");
    await wallet.close();
    await wallet.send("eve-with-a-very-long-handle-30", "900", "x".repeat(80));
    await expect(page.getByTestId("send-error")).toBeVisible();
    await look("send-refused");
    await page.getByTestId("send-amount").fill("1.005");
    await page.getByTestId("send-submit").click();
    await expect(page.getByTestId("send-amount-problem")).toBeVisible();
    await page.getByTestId("send-amount").fill("1");
    await control(request, "lose", { path: "/api/transfers" });
    await page.getByTestId("send-submit").click();
    await expect(page.getByTestId("send-unanswered")).toBeVisible();
    await look("send-unanswered");
    await wallet.close();
    await look("wallet");
    await page.getByTestId("bell").click();
    await expect(page.getByTestId("notification").first()).toBeVisible();
    await look("bell");
    await page.keyboard.press("Escape");
    await page.goto(`/cash-outs/${quiet}`);
    await expect(page.getByTestId("movement-entries")).toHaveCount(1);
    await look("cash-out");
    await page.getByTestId("nav-money").click();
    await expect(page.getByTestId("funding-row").first()).toBeVisible();
    await look("money");
    await page.getByTestId("nav-outside").click();
    await expect(page.getByTestId("payout").first()).toBeVisible();
    await page.getByTestId("rush-shop").fill("chloes-cafe");
    await page.getByTestId("rush-start").click();
    await expect(page.getByTestId("crowd-run")).toBeVisible();
    await look("outside");
    await actAs(page, "operator");
    if (!page.url().endsWith("/books")) await page.getByTestId("nav-books").click();
    await page.getByTestId("check-now").click();
    await expect(page.getByTestId("question-network")).toHaveAttribute("data-answer", "yes");
    await look("books");
  });
}
/** Texts under 4.5:1 (3:1 when large) on what is really behind them, and controls without a name. */
async function problems(page: Page): Promise<string[]> {
  return page.evaluate(() => {
    const canvas = document.createElement("canvas").getContext("2d", { willReadFrequently: true })!;
    const paint = (layers: string[]) => {
      canvas.clearRect(0, 0, 1, 1);
      for (const colour of layers) {
        canvas.fillStyle = colour;
        canvas.fillRect(0, 0, 1, 1);
      }
      return [...canvas.getImageData(0, 0, 1, 1).data].slice(0, 3);
    };
    const light = (rgb: number[]) => {
      const [r, g, b] = rgb.map((v) => (v / 255 <= 0.04045 ? v / 255 / 12.92 : ((v / 255 + 0.055) / 1.055) ** 2.4));
      return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    };
    const found = new Set<string>();
    const texts = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    while (texts.nextNode()) {
      const element = texts.currentNode.parentElement!;
      if (!texts.currentNode.textContent!.trim() || !element.checkVisibility() || element.closest(":disabled, [data-testid=toast]")) continue;
      const style = getComputedStyle(element);
      const layers: string[] = [];
      for (let e: Element | null = element; e; e = e.parentElement) layers.unshift(getComputedStyle(e).backgroundColor);
      const behind = paint(["white", ...layers]);
      const [a, b] = [light(behind), light(paint([`rgb(${behind})`, style.color]))];
      const ratio = (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
      const large = parseFloat(style.fontSize) >= 24 || (parseFloat(style.fontSize) >= 18.66 && Number(style.fontWeight) >= 700);
      if (ratio < (large ? 3 : 4.5)) found.add(`${ratio.toFixed(2)}: "${texts.currentNode.textContent!.trim().slice(0, 40)}"`);
    }
    for (const control of document.querySelectorAll<HTMLInputElement>("input, select, textarea, button")) {
      if (control.checkVisibility() && !control.textContent!.trim() && !control.labels?.length && !control.getAttribute("aria-label")) found.add(`no name: ${control.outerHTML.slice(0, 80)}`);
    }
    return [...found];
  });
}
