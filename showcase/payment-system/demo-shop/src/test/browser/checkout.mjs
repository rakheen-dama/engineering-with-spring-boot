// The checkout page in a real browser, with Copperbell and its card fields as stubs: CheckoutBrowserTest runs this.
//   node checkout.mjs <the app's qa folder, for its Playwright> <shop url> <stub url>
import { createRequire } from "node:module";

const [, , qa, shopUrl, stubUrl] = process.argv;
const { chromium, expect } = createRequire(qa + "/package.json")("@playwright/test");
const UNKNOWN = "We don't know yet; don't pay again, we'll update this page";
const stub = (path) => fetch(stubUrl + path, { method: "POST" });

const browser = await chromium.launch();
try {
  const tab = await browser.newPage({ viewport: { width: 900, height: 800 } });
  const problems = [];
  tab.on("pageerror", (error) => problems.push(error.message));
  const sent = [];
  tab.on("request", (request) => { if (request.url().endsWith("/pay")) sent.push(request.postDataJSON()); });
  const pay = tab.getByTestId("pay"), result = tab.getByTestId("result"), payment = tab.getByTestId("payment-intent");
  const newOrder = async () => {
    const before = await payment.textContent();
    await tab.getByTestId("new-order").click();
    await expect(payment).toHaveText(/^pi_/);
    expect(await payment.textContent()).not.toBe(before);
    await expect(result).toHaveText("");
    return payment.textContent();
  };

  // Opening the page makes an order; Pay waits for the card fields.
  await tab.goto(shopUrl);
  await expect(payment).toHaveText(/^pi_/);
  await expect(pay).toBeEnabled();
  await stub("/stub/charge?status=succeeded");
  await pay.click();
  await expect(result).toHaveText("Paid");
  await expect(pay).toBeDisabled();
  if (process.env.SCREENSHOT) await tab.screenshot({ path: process.env.SCREENSHOT });

  // A decline offers another card: a new token and a new key.
  await newOrder();
  await stub("/stub/charge?status=failed&declineCode=card_declined");
  await stub("/stub/charge?status=succeeded");
  await pay.click();
  await expect(result).toHaveText("Declined, try another card");
  await pay.click();
  await expect(result).toHaveText("Paid");
  expect(sent.at(-1).token).not.toBe(sent.at(-2).token);
  expect(sent.at(-1).idempotencyKey).not.toBe(sent.at(-2).idempotencyKey);

  // The shop's answer is lost: pressing Pay again sends the same two.
  await newOrder();
  await stub("/stub/charge?status=succeeded");
  await stub("/stub/charge?status=succeeded");
  await tab.route("**/orders/*/pay", async (route) => { await route.fetch(); await route.abort("connectionreset"); }, { times: 1 });
  await pay.click();
  await expect(tab.locator("#note")).toContainText("Press Pay again");
  await expect(result).toHaveText("");
  await pay.click();
  await expect(result).toHaveText("Paid");
  expect(sent.at(-1)).toEqual(sent.at(-2));

  // Nobody knows yet: no second payment, and the page finds out by itself.
  for (const [status, lastError, message] of [["succeeded", "", "Paid"], ["requires_payment_method", "not_received", "Declined, try another card"]]) {
    const id = await newOrder();
    await stub(`/stub/intent?id=${id}&status=processing`);
    await stub("/stub/charge?status=unknown");
    await pay.click();
    await expect(result).toHaveText(UNKNOWN);
    await expect(pay).toBeDisabled();
    await stub(`/stub/intent?id=${id}&status=${status}&lastError=${lastError}`);
    await expect(result).toHaveText(message);
  }
  await expect(pay).toBeEnabled();

  // The card fields refuse: their message, no charge, and Pay again.
  await newOrder();
  const before = sent.length;
  await tab.frames().find((f) => f.url().includes("card.html")).evaluate(() => { window.refuse = true; });
  await pay.click();
  await expect(tab.locator("#note")).toHaveText("Check the card number.");
  await expect(pay).toBeEnabled();
  expect(sent.length).toBe(before);

  // A message that isn't from Copperbell's frame is ignored.
  await tab.evaluate(() => window.postMessage({ type: "copperbell:token", requestId: "x", token: "tok_forged" }, "*"));
  expect(problems).toEqual([]);
} finally {
  await browser.close();
}
