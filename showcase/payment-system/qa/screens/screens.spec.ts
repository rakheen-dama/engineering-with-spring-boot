import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

const control = async (request: APIRequestContext, what: string, data: object = {}) => {
  const answer = await request.post(`/__mock/${what}`, { data });
  expect(answer.ok(), `${what}: ${answer.status()}`).toBe(true);
  return answer.status() === 204 ? null : answer.json();
};

async function signIn(page: Page, username: string, hash = "") {
  await page.goto(`/${hash}`);
  await fillSignIn(page, username);
}
async function fillSignIn(page: Page, username: string) {
  await page.getByTestId("username").fill(username);
  await page.getByTestId("password").fill("demo");
  await page.getByTestId("sign-in").click();
  await expect(page.getByTestId("signed-in-as")).toHaveAttribute("data-username", username);
}
const row = (page: Page, id: string) => page.locator(`[data-testid="payment-row"][data-payment-id="${id}"]`);

let errors: string[];
test.beforeEach(async ({ page, request }) => {
  await control(request, "reset");
  errors = [];
  page.on("pageerror", (e) => errors.push(String(e)));
});
test.afterEach(() => expect(errors, "no script error").toEqual([]));

test("sign-in: a wrong password is refused, each role gets its own screens", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByTestId("username")).toBeFocused();
  await page.getByTestId("username").fill("demo");
  await page.getByTestId("password").fill("wrong");
  await page.getByTestId("sign-in").click();
  await expect(page.getByTestId("sign-in-error")).toHaveText("The user name or the password is wrong.");
  await expect(page.getByTestId("password")).toHaveValue("");
  await expect(page.getByTestId("open-demo-shop")).toHaveAttribute("href", "http://127.0.0.1:31140");
  await fillSignIn(page, "demo");
  await expect(page.getByRole("navigation", { name: "screens" }).getByRole("link")).toHaveText(["Payments", "Developers"]);
  await page.getByTestId("sign-out").click();
  await fillSignIn(page, "operator");
  await expect(page.getByRole("navigation", { name: "screens" }).getByRole("link")).toHaveText(["Reconciliation", "Ledger", "Outside world"]);
});

test("sign-in: too many tries says to wait, not that the password is wrong", async ({ page, request }) => {
  await page.goto("/");
  await expect(page.getByTestId("username")).toBeFocused();
  await control(request, "fail", { path: "/api/session", status: 429, code: "too-many-attempts" });
  await page.getByTestId("username").fill("demo");
  await page.getByTestId("password").fill("guess");
  await page.getByTestId("sign-in").click();
  await expect(page.getByTestId("sign-in-error")).toHaveText("Too many tries for this user name. Wait a minute, then try again.");
});

test("every change carries the CSRF token, also after it changed behind the page's back", async ({ page, context, request }) => {
  const payment = await control(request, "create");
  await signIn(page, "demo", `#/payments?id=${payment.id}`);
  await expect(page.getByTestId("details-status")).toHaveText("awaiting card");
  await context.addCookies([{ name: "XSRF-TOKEN", value: "fresh", url: "http://localhost:31191" }]);
  const sent = page.waitForRequest((r) => r.url().endsWith("/cancel"));
  await page.getByTestId("cancel-payment").click();
  await page.getByTestId("cancel-confirm").click();
  expect((await sent).headers()["x-xsrf-token"]).toBe("fresh");
  await expect(page.getByTestId("details-status")).toHaveText("canceled");
  await expect(page.getByTestId("state-canceled")).toHaveAttribute("aria-current", "step");

  // A refusal for the token alone: ask for the token and send it once more.
  const other = await control(request, "create");
  await page.goto(`/#/payments?id=${other.id}`);
  let refusals = 0;
  await page.route("**/cancel", async (route) => {
    if (refusals++ === 0) await route.fulfill({ status: 403, contentType: "application/problem+json", body: JSON.stringify({ type: "about:blank", title: "Forbidden", status: 403, detail: "token", code: "csrf" }) });
    else await route.continue();
  });
  await page.getByTestId("cancel-payment").click();
  await page.getByTestId("cancel-confirm").click();
  await expect(page.getByTestId("details-status")).toHaveText("canceled");
  expect(refusals).toBe(2);
});

test("a session that ended leads to the sign-in, and the same user goes on where they were", async ({ page, request }) => {
  const payment = await control(request, "create");
  await signIn(page, "demo", `#/payments?id=${payment.id}`);
  await expect(page.getByTestId("details-id")).toHaveText(payment.id);
  await control(request, "end-sessions");
  await page.getByTestId("payments-refresh").click();
  await expect(page.getByTestId("session-expired")).toBeVisible();
  await expect(page.getByTestId("payments")).toHaveCount(0);
  await fillSignIn(page, "demo");
  await expect(page.getByTestId("details-id")).toHaveText(payment.id);
});

test("nothing of one user is left for the next", async ({ page, request }) => {
  const payment = await control(request, "create");
  await signIn(page, "demo", `#/payments?id=${payment.id}`);
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("request-log")).toContainText(payment.id);
  // An answer for the first user that is still on its way when the second signs in.
  let late: (() => Promise<void>) | undefined;
  await page.route("**/api/balance", async (route) => {
    if (late) return route.continue();
    const answer = await route.fetch();
    late = () => route.fulfill({ response: answer }).catch(() => {});
  });
  await page.getByTestId("payment-refresh").click();
  await page.evaluate(() => window.dispatchEvent(new Event("focus")));
  await expect.poll(() => !!late).toBe(true);
  await page.getByTestId("sign-out").click();
  await expect(page.getByTestId("sign-in-form")).toBeVisible();
  expect(new URL(page.url()).hash).toBe("");
  await fillSignIn(page, "other");
  await late!();
  await expect(page.getByTestId("signed-in-as")).toContainText("Other Prints");
  await expect(page.getByTestId("payment-row")).toHaveCount(1);
  await expect(page.getByTestId("payment-amount")).toHaveText("£49.00");
  await expect(page.getByTestId("balance-amount")).toHaveText("£49.00");
  await expect(page.getByTestId("behind-the-scenes-toggle")).toHaveAttribute("aria-expanded", "false");
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("request-log")).not.toContainText(payment.id);
  await page.goto(`/#/payments?id=${payment.id}`);
  await expect(page.getByTestId("payment-details").getByTestId("error-banner")).toContainText("404");
});

test("another tab signs in as somebody else: this one follows", async ({ page, context }) => {
  await signIn(page, "demo");
  const tab = await context.newPage();
  await tab.goto("/");
  await tab.getByTestId("sign-out").click();
  await expect(page.getByTestId("sign-in-form")).toBeVisible();
  await fillSignIn(tab, "operator");
  await expect(page.getByTestId("signed-in-as")).toHaveAttribute("data-username", "operator");
  await expect(page.getByTestId("nav-payments")).toHaveCount(0);
});

test("Payments: strip, attempts, history, webhooks and facts; live only while it is processing", async ({ page, request }) => {
  const payment = await control(request, "create", { amount: 2499 });
  await control(request, "pay", { id: payment.id, outcome: "declined" });
  await signIn(page, "demo", `#/payments?id=${payment.id}`);
  await expect(page.getByTestId("state-requires_payment_method")).toHaveAttribute("aria-current", "step");
  await expect(page.getByTestId("state-back")).toContainText("once, last for card_declined");
  await expect(page.getByTestId("attempt-status")).toHaveText(["failed (card_declined)"]);

  await control(request, "pay", { id: payment.id, outcome: "lost" });
  await page.getByTestId("payment-refresh").click();
  await expect(page.getByTestId("details-status")).toHaveText("processing");
  await expect(page.getByTestId("attempt-status")).toHaveText(["failed (card_declined)", "unknown"]);
  await expect(page.getByTestId("attempt-settled-by").last()).toHaveText("nobody yet");
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("fact-no-answer")).toContainText("no answer after 8 s");

  await control(request, "settle", { id: payment.id }); // nobody touches the page
  await expect(page.getByTestId("details-status")).toHaveText("succeeded");
  await expect(row(page, payment.id)).toHaveAttribute("data-status", "succeeded");
  await expect(page.getByTestId("attempt-settled-by").last()).toContainText("inquiry");
  await expect(page.getByTestId("history-row").last()).toContainText("succeeded");
  await expect(page.getByTestId("history-waiting")).toHaveCount(0);
  await expect(page.getByTestId("payment-webhook").last()).toHaveAttribute("data-type", "payment_intent.succeeded");
  await expect(page.getByTestId("fact-journal-posted")).toContainText("+24.99 network receivable");
});

test("a quiet screen asks nothing", async ({ page }) => {
  await page.clock.install();
  await signIn(page, "demo");
  await expect(page.getByTestId("payment-row").first()).toBeVisible();
  await expect(page.getByTestId("balance-amount").first()).toBeVisible();
  await expect(page.getByTestId("system-health")).toHaveText("all services up");
  const asked: string[] = [];
  page.on("request", (r) => asked.push(r.url()));
  await page.clock.runFor(20_000); // health alone is asked again, after 30 s
  expect(asked).toEqual([]);
});

test("Payments: pages and the status filter", async ({ page }) => {
  await signIn(page, "demo");
  await expect(page.getByTestId("payment-row")).toHaveCount(25);
  const first = await page.getByTestId("payment-row").first().getAttribute("data-payment-id");
  await page.getByTestId("payments-next").click();
  await expect(page.getByTestId("payments-page")).toHaveText("page 2");
  await expect(page.getByTestId("payment-row")).toHaveCount(3);
  await page.getByTestId("payments-filter").selectOption("succeeded");
  await expect(page.getByTestId("payments-page")).toHaveCount(0);
  expect(new Set(await page.getByTestId("payment-status").allTextContents())).toEqual(new Set(["succeeded"]));
  await page.getByTestId("payments-filter").selectOption("processing");
  await expect(page.getByTestId("payments-empty")).toHaveText("No payment has this status.");
  await page.getByTestId("payments-filter").selectOption("");
  await expect(page.getByTestId("payment-row").first()).toHaveAttribute("data-payment-id", first!);
});

test("the change stream is down: the history says so, the panel too, and it comes back by itself", async ({ page, request }) => {
  await control(request, "stream", { state: "down" });
  const payment = await control(request, "create");
  await control(request, "pay", { id: payment.id, outcome: "succeeded" });
  await signIn(page, "demo", `#/payments?id=${payment.id}`);
  await expect(page.getByTestId("history-waiting")).toContainText("Not arrived yet");
  await page.getByTestId("behind-the-scenes-toggle").click();
  await expect(page.getByTestId("change-stream-state")).toHaveText("down");
  await expect(page.getByTestId("fact-stream-behind")).toContainText("1.2 MB waiting");
  await control(request, "stream", { state: "streaming" });
  await expect(page.getByTestId("change-stream-state")).toHaveText("streaming", { timeout: 8000 });
});

test("one service down costs its own part of the screen, and it recovers by itself", async ({ page, request }) => {
  const payment = await control(request, "create");
  const down = { status: 502, code: "upstream-unavailable", service: "reconciliation-service" };
  await control(request, "fail", { path: "/api/balance", ...down });
  await control(request, "fail", { path: `/api/payments/${payment.id}/history`, ...down });
  await signIn(page, "demo", `#/payments?id=${payment.id}`);
  await expect(page.getByTestId("balance-error")).toContainText("502");
  await expect(page.getByTestId("history-error")).toContainText("reconciliation-service");
  await expect(page.getByTestId("details-status")).toHaveText("awaiting card");
  await expect(page.getByTestId("system-health")).toContainText("reconciliation-service down");
  await control(request, "fail", { path: "/api/balance", status: null });
  await control(request, "fail", { path: `/api/payments/${payment.id}/history`, status: null });
  await expect(page.getByTestId("balance-error")).toHaveCount(0, { timeout: 8000 });
  await expect(page.getByTestId("history-row")).toHaveCount(1, { timeout: 8000 });
});

test("a payment that moved on can't be canceled, and the screen shows where it is", async ({ page, request }) => {
  const payment = await control(request, "create");
  await signIn(page, "demo", `#/payments?id=${payment.id}`);
  await page.getByTestId("cancel-payment").click();
  await control(request, "pay", { id: payment.id, outcome: "succeeded" });
  await page.getByTestId("cancel-confirm").click();
  await expect(page.getByTestId("cancel-error")).toHaveAttribute("data-code", "payment-not-cancelable");
  await expect(page.getByTestId("details-status")).toHaveText("succeeded");
});

test("Developers: the secret is shown once; refusals say why; the log has every attempt", async ({ page, request }) => {
  await control(request, "reset");
  await signIn(page, "demo", "#/developers");
  await expect(page.getByTestId("publishable-key")).toHaveText(/^pk_test_demo/);
  await expect(page.getByTestId("signing-example")).toContainText("pk_test_demo");
  const add = async (address: string) => {
    await page.getByTestId("endpoint-address").fill(address);
    await page.getByTestId("add-endpoint").click();
  };
  await add("https://shop.example/hooks");
  await expect(page.getByTestId("secret-value")).toHaveText(/^whsec_[0-9a-f]{48}$/);
  await expect(page.getByTestId("endpoint-row")).toHaveCount(2);
  await add("http://127.0.0.1/hooks");
  await expect(page.getByTestId("add-endpoint-error")).toHaveAttribute("data-code", "webhook-url-refused");
  await expect(page.getByTestId("secret-value")).toBeVisible(); // a later refusal doesn't take the secret away
  await page.getByTestId("secret-stored").click();
  await expect(page.getByTestId("secret-value")).toHaveCount(0);
  await add("https://shop.example/hooks");
  await expect(page.getByTestId("add-endpoint-error")).toHaveAttribute("data-code", "webhook-endpoint-exists");
  await page.getByTestId("endpoint-row").filter({ hasText: "shop.example" }).getByTestId("delete-endpoint").click();
  await page.getByTestId("delete-endpoint-confirm").click();
  await expect(page.getByTestId("endpoint-row")).toHaveCount(1);

  await page.getByTestId("delivery-row").first().getByRole("link").first().click();
  await expect(page.getByTestId("delivery-attempt")).toHaveCount(1);
  await expect(page.getByTestId("delivery-payload")).toContainText('"payment_intent');
  await page.getByTestId("deliveries-status").selectOption("failed");
  await expect(page.getByTestId("deliveries")).toContainText("No deliveries.");
});

test("Reconciliation: run today's file once, whatever the clicks; review with a note", async ({ page }) => {
  await signIn(page, "operator");
  await expect(page.getByTestId("run-row")).toHaveCount(2);
  await page.getByTestId("run-settlement").dblclick();
  await expect(page.getByTestId("run-row")).toHaveCount(3);
  await expect(page.getByTestId("run-row").first()).toHaveAttribute("data-state", "done");
  const missing = page.locator('[data-testid="discrepancy-row"][data-kind="missing_at_network"]');
  await expect(missing.getByTestId("discrepancy-kind")).toHaveText("missing at network");
  await expect(missing.getByTestId("discrepancy-theirs")).toHaveText("no record");
  await missing.getByTestId("review").click();
  await expect(page.getByTestId("review-save")).toBeDisabled();
  await page.getByTestId("review-note").fill("asked the network");
  await page.getByTestId("review-save").click();
  await expect(missing.getByTestId("discrepancy-review")).toContainText("asked the network");
  await expect(missing.getByTestId("discrepancy-review")).toContainText("operator");
  await expect(missing).toHaveAttribute("data-state", "open");
});

test("Reconciliation says once that its service is down", async ({ page, request }) => {
  await control(request, "fail", { path: "/api/operator/*", status: 502, code: "upstream-unavailable", service: "reconciliation-service" });
  await signIn(page, "operator");
  await expect(page.getByTestId("error-banner")).toHaveCount(1);
  await expect(page.getByTestId("error-banner")).toContainText("reconciliation-service unavailable");
});

test("Ledger: signs, a zero total, and a reference's journal with its two legs", async ({ page }) => {
  await signIn(page, "operator", "#/ledger");
  await expect(page.getByTestId("ledger-balanced")).toHaveText("adds up to zero");
  await expect(page.getByTestId("ledger-total")).toHaveText(["€0.00", "£0.00", "$0.00"]);
  await expect(page.locator('[data-account="network_receivable"][data-currency="usd"]')).toHaveText(/^\+\$/);
  await expect(page.locator('[data-account="merchant_payable"][data-currency="usd"]')).toHaveText(/^−\$/);
  await page.getByTestId("open-item").first().getByRole("link").click();
  await expect(page.getByTestId("journal")).toHaveCount(1);
  await expect(page.getByTestId("journal-leg")).toHaveText([/network receivable\+/, /merchant payable−/]);
});

test("Outside world: the banner, the faults, the settlement file, the shop's answers", async ({ page, request }) => {
  const payment = await control(request, "create", { amount: 1300 });
  await control(request, "pay", { id: payment.id, outcome: "succeeded" });
  await signIn(page, "operator", "#/outside");
  await expect(page.getByTestId("outside-banner")).toContainText("This is not Copperbell.");
  await page.getByTestId("lose-answer").click();
  await page.getByTestId("slow-answer").click();
  await expect(page.getByTestId("fault-waiting")).toHaveText(["lose the answer", "answer slowly (3000 ms)"]);
  await page.getByTestId("clear-faults").click();
  await expect(page.getByTestId("faults-waiting")).toContainText("answered normally");
  await page.getByTestId("outside-payment").fill(payment.id);
  await page.getByTestId("outside-search").click();
  await expect(page.getByTestId("network-approvals")).toHaveText("1 approval");
  const record = page.getByTestId("network-record");
  await record.getByTestId("settle-amount").fill("12.505");
  await expect(record.getByTestId("settle-as")).toBeDisabled();
  await record.getByTestId("settle-amount").fill("12.50");
  await record.getByTestId("settle-as").click();
  await expect(record.getByTestId("settlement-says")).toHaveText("yes, as $12.50");
  await record.getByTestId("leave-out").click();
  await expect(record.getByTestId("settlement-says")).toHaveText("left out");
  await record.getByTestId("put-back").click();
  await expect(record.getByTestId("settlement-says")).toHaveText("yes, as $12.50");
  await page.getByTestId("shop-unavailable").check();
  await expect(page.getByTestId("shop-normal")).toBeEnabled(); // saved
  await page.reload();
  await expect(page.getByTestId("shop-unavailable")).toBeChecked();
});

test("keyboard only: sign in, open a payment, open the panel", async ({ page }) => {
  await page.goto("/");
  await expect(page.getByTestId("username")).toBeFocused();
  await page.keyboard.type("demo");
  await page.keyboard.press("Tab");
  await page.keyboard.type("demo");
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("payment-row").first()).toBeVisible();
  const tabTo = async (testId: string) => {
    for (let i = 0; i < 60; i++) {
      await page.keyboard.press("Tab");
      if (await page.evaluate((id) => document.activeElement?.getAttribute("data-testid") === id, testId)) return;
    }
    throw new Error(`${testId} can't be reached with Tab`);
  };
  await tabTo("payment-row");
  await page.keyboard.press("Enter");
  await expect(page.getByTestId("payment-details")).toBeVisible();
  await tabTo("behind-the-scenes-toggle");
  await page.keyboard.press("Space");
  await expect(page.getByTestId("request-log")).toBeVisible();
});

for (const theme of ["light", "dark"] as const) {
  test(`${theme} theme: every text has a contrast of at least 4.5:1, every field a name`, async ({ page, request }) => {
    const payment = await control(request, "create");
    await control(request, "pay", { id: payment.id, outcome: "declined" });
    await control(request, "pay", { id: payment.id, outcome: "lost" });
    await page.addInitScript((t) => localStorage.setItem("theme", t), theme);
    await page.goto("/");
    expect(await problems(page), "sign-in").toEqual([]);
    await fillSignIn(page, "demo");
    await page.getByTestId("behind-the-scenes-toggle").click();
    const screens = async (names: [string, string][]) => {
      for (const [hash, shown] of names) {
        await page.goto(`/${hash}`);
        await expect(page.getByTestId(shown).first()).toBeVisible();
        expect(await problems(page), hash).toEqual([]);
        await page.screenshot({ path: test.info().outputPath(`${shown}-${theme}.png`), fullPage: true });
      }
    };
    await screens([[`#/payments?id=${payment.id}`, "payment-webhook"], ["#/developers?delivery=1", "delivery-attempt"]]);
    await page.getByTestId("sign-out").click();
    await fillSignIn(page, "operator");
    await screens([["#/reconciliation", "discrepancy-row"], ["#/ledger", "journal"], ["#/outside", "network-record"]]);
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
