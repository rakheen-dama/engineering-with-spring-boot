// The people in front of an outage, in real browsers opened before it: a customer with a card typed in, a merchant on
// Payments and the operator on Ledger. What does each read during it and after it?
import { mkdirSync } from "node:fs";
import { chromium } from "@playwright/test";
import { BASE_URL, SHOP_URL, password } from "../support/env.ts";
import { APPROVED, sleep, sql } from "./lib.mjs";

export class People {
  async before(dir) {
    this.dir = dir; mkdirSync(dir, { recursive: true });
    this.browser = await chromium.launch();
    const page = async () => (await this.browser.newContext({ baseURL: BASE_URL, viewport: { width: 1280, height: 900 } })).newPage();
    this.shop = await page();
    await this.shop.goto(SHOP_URL);
    const fields = this.shop.frameLocator('[data-testid="card-frame"]');
    for (const [id, value] of [["card-number", APPROVED], ["card-expiry", "1230"], ["card-cvc", "123"]]) await fields.getByTestId(id).pressSequentially(value);
    this.payment = (await this.shop.getByTestId("payment-intent").textContent()).trim();
    for (const [user, hash] of [["demo", "#/payments"], ["operator", "#/ledger"]]) {
      const p = (this[user] = await page());
      await p.goto("/");
      await p.getByTestId("username").fill(user);
      await p.getByTestId("password").fill(password(user));
      await p.getByTestId("sign-in").click();
      await p.getByTestId("signed-in-as").waitFor();
      await p.goto(`/${hash}`);
    }
  }
  async read(when) {
    const shop = `${await this.shop.getByTestId("result").textContent()} | ${await this.shop.locator("#note").textContent()}`;
    const says = { customer: shop };
    for (const user of ["demo", "operator"]) says[user] = (await this[user].locator('[data-testid$="-error"], [role="alert"], [data-testid="session-expired"], [data-testid="sign-in-error"]').allInnerTexts()).map((t) => t.replace(/\s+/g, " ").trim()).filter(Boolean).join(" / ") || "no error shown";
    for (const who of ["shop", "demo", "operator"]) await this[who].screenshot({ path: `${this.dir}/${when}-${who}.png`, fullPage: true });
    console.log(`people, ${when}:`, says);
    return says;
  }
  async during() {
    await this.shop.getByTestId("pay").click();
    await Promise.all([this.demo.reload().catch(() => {}), this.operator.reload().catch(() => {})]);
    await sleep(21_000);                                       // longer than the shop's 20 s wait for Copperbell
    return this.read("during");
  }
  /** Does as the page says: presses Pay again if it may. */
  async after() {
    const pay = this.shop.getByTestId("pay"), until = Date.now() + 120_000;
    let presses = 0;
    while (Date.now() < until && (await this.shop.getByTestId("result").textContent()) !== "Paid") { if (await pay.isEnabled()) { await pay.click(); presses++; } await sleep(3000); }
    const says = await this.read("after");
    const approvals = sql("cardnetwork", `SELECT count(*) n FROM authorizations WHERE order_id = '${this.payment}' AND status = 'approved'`)[0].n;
    console.log(`the customer pressed Pay ${presses}× more; approvals of this payment: ${approvals}`);
    await this.browser.close();
    return { says, approvals };
  }
}
