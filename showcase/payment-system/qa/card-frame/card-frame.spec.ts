import { expect, test, type Page } from "@playwright/test";

// The plan's third risk: Copperbell's card fields (http://localhost:31100) inside a shop's page
// (http://127.0.0.1:31140). What it proves is listed in contracts/README.md, "Risk checks".
const SHOP = "http://127.0.0.1:31140";
const NUMBER = "4242424242424242";

const frame = (page: Page) => page.frameLocator("#card");
const accepted = (page: Page) => page.evaluate(() => (window as any).accepted as any[]);

async function fill(page: Page, cvc = "123") {
  await expect.poll(() => accepted(page)).toContainEqual({ type: "copperbell:ready" });
  await frame(page).getByTestId("card-number").pressSequentially(NUMBER);
  await frame(page).getByTestId("card-expiry").pressSequentially("1230");
  await frame(page).getByTestId("card-cvc").fill(cvc);
}

test("a card typed into the frame becomes a token, and the shop gets nothing else", async ({ page, request }) => {
  const violations: string[] = [];
  page.on("console", (message) => { if (message.type() === "error") violations.push(message.text()); });
  await page.goto(SHOP);
  await fill(page);
  const card = page.frames().find((f) => f.url().includes("/v1/elements/card.html"))!;
  expect(await card.evaluate(() => ({ secure: isSecureContext, subtle: typeof crypto.subtle, origin: location.origin })))
    .toEqual({ secure: true, subtle: "object", origin: "http://localhost:31100" });

  await page.evaluate(() => (window as any).tokenize("r1"));

  await expect.poll(() => accepted(page)).toContainEqual({
    type: "copperbell:token", requestId: "r1", token: "tok_0123456789abcdefABCDEFgh",
    card: { brand: "visa", last4: "4242", expMonth: 12, expYear: 2030 },
  });
  const decrypted = await (await request.get("http://localhost:31100/decrypted")).json();
  expect(decrypted.at(-1)).toEqual({
    authorization: "Bearer pk_test_demo", version: 1, keyId: "key_test",
    card: { number: NUMBER, expMonth: 12, expYear: 2030, cvc: "123", issuedAt: 1797580800 },
  });
  const atTheShop = JSON.stringify([await page.evaluate(() => (window as any).everything), await (await request.get(`${SHOP}/received`)).json()]);
  expect(atTheShop).toContain("tok_0123456789abcdefABCDEFgh");
  expect(atTheShop).not.toContain(NUMBER);
  expect(await page.evaluate(() => { try { return (document.getElementById("card") as HTMLIFrameElement).contentWindow!.document.title; } catch (e) { return (e as Error).name; } }))
    .toBe("SecurityError");
  expect(violations).toEqual([]);
});

test("a wrong card is refused in the frame and by code, not by digit", async ({ page }) => {
  await page.goto(SHOP);
  await expect.poll(() => accepted(page)).toContainEqual({ type: "copperbell:ready" });
  await page.evaluate(() => (window as any).tokenize("empty"));
  await expect.poll(() => accepted(page)).toContainEqual(expect.objectContaining({ type: "copperbell:error", requestId: "empty", code: "incomplete" }));
  await fill(page, "999");
  await page.evaluate(() => (window as any).tokenize("refused"));
  await expect.poll(() => accepted(page)).toContainEqual(expect.objectContaining({ type: "copperbell:error", requestId: "refused", code: "card-invalid" }));
  await expect(frame(page).getByTestId("card-cvc")).toHaveAttribute("aria-invalid", "true");
});

for (const [what, path] of [["key", "**/v1/elements/key"], ["token", "**/v1/tokens"]]) {
  test(`the shop gets an answer even when the ${what} request gets none`, async ({ page }) => {
    let asked = 0;
    await page.route(path, () => { asked++; });               // never answered
    await page.clock.install();
    await page.goto(SHOP);
    await fill(page);
    await page.evaluate(() => (window as any).tokenize("stalled"));
    await expect.poll(() => asked).toBe(1);
    await page.clock.fastForward(21_000);
    await expect.poll(() => accepted(page)).toContainEqual(expect.objectContaining({ type: "copperbell:error", requestId: "stalled", code: "unreachable" }));
    expect(asked, "a token is never asked for twice").toBe(1);
  });
}

test("another origin can neither ask the frame for a token nor forge one for the shop", async ({ page }) => {
  await page.goto(SHOP);
  await fill(page);
  await page.evaluate(() => (document.getElementById("evil") as HTMLIFrameElement).contentWindow!.postMessage("go", "*"));
  // The forged message has arrived (it is in everything), so the evil frame's other message was sent before it.
  await expect.poll(() => page.evaluate(() => JSON.stringify((window as any).everything))).toContain("tok_forged");
  await page.evaluate(() => (window as any).tokenize("mine"));
  await expect.poll(() => accepted(page)).toContainEqual(expect.objectContaining({ requestId: "mine" }));
  expect((await accepted(page)).map((m) => m.requestId ?? m.type)).toEqual(["copperbell:ready", "mine"]);
});

test("the browser shows the fields in no page but the shop's", async ({ page, request }) => {
  const blocked = page.waitForEvent("console", (m) => /frame-ancestors/.test(m.text()));
  await page.goto("http://localhost:31140/");                  // the same server under another origin
  await blocked;
  await expect(frame(page).getByTestId("card-number")).toHaveCount(0);
  const refused = await request.get("http://localhost:31100/v1/elements/card.html?pk=x&parent=http%3A%2F%2Flocalhost%3A31140");
  expect(refused.status()).toBe(400);
});

test("the dashboard's session cookie reaches a shop on localhost, so the shop is on 127.0.0.1", async ({ page, request }) => {
  await page.goto("http://localhost:31100/sign-in");
  await page.goto("http://localhost:31140/cookie-check");
  await page.goto(`${SHOP}/cookie-check`);
  const seen = (await (await request.get(`${SHOP}/received`)).json()).filter((r: any) => r.path === "/cookie-check");
  expect(seen.map((r: any) => [r.host, r.cookie])).toEqual([
    ["localhost:31140", "COPPERBELL_SESSION=secret"],
    ["127.0.0.1:31140", null],
  ]);
});
