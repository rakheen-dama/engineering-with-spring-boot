import { expect, type APIRequestContext, type Locator, type Page } from "@playwright/test";
import { Api } from "./api";
import { password, type User } from "./env";

// The dashboard, as an API (checks that need exact numbers) and as a page.

export class Dashboard extends Api {
  constructor(request: APIRequestContext, readonly user: User) {
    super(request);
  }

  protected override async headers(method: string): Promise<Record<string, string>> {
    if (method === "GET") return {};
    const token = (await this.request.storageState()).cookies.find((c) => c.name === "XSRF-TOKEN")?.value;
    return { "X-XSRF-TOKEN": token ? decodeURIComponent(token) : "" };
  }

  /** GET /api/session hands out the CSRF cookie, before the sign-in and again after it. */
  async signIn(secret = password(this.user)) {
    await this.call("GET", "/api/session");
    await this.post("/api/session", { username: this.user, password: secret });
    expect((await this.get("/api/session")).username).toBe(this.user);
  }

  /** Every page of a list. */
  async all<T = any>(path: string): Promise<T[]> {
    const items: T[] = [];
    let cursor: string | null = null;
    do {
      const page: { items: T[]; nextCursor: string | null } = await this.get(`${path}${path.includes("?") ? "&" : "?"}limit=100${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ""}`);
      items.push(...page.items);
      cursor = page.nextCursor;
    } while (cursor);
    return items;
  }

  // ── a merchant's ──
  payment(id: string) {
    return this.get(`/api/payments/${id}`);
  }

  /** "payment_intent processing", ... in the order of the write-ahead log. */
  async history(id: string): Promise<string[]> {
    return (await this.get(`/api/payments/${id}/history`)).items.map((c: any) => `${c.entity} ${c.status}`);
  }

  async balance(currency = "usd"): Promise<number> {
    return (await this.get("/api/balance")).available.find((b: any) => b.currency === currency)?.amount ?? 0;
  }

  // ── the operator's ──
  network(payment: string): Promise<{ approvals: number; items: any[] }> {
    return this.get(`/api/demo/network/authorizations?order=${payment}`);
  }

  /** What the card network recorded for a payment as approved and not reversed. */
  async approvals(payment: string): Promise<number> {
    const { approvals, items } = await this.network(payment);
    expect(approvals, "the network's count is the count of its approved records").toBe(items.filter((i) => i.status === "approved").length);
    return approvals;
  }

  async shopWebhooks(payment: string): Promise<{ eventId: string; type: string; verified: boolean; repeat: boolean; answered: number }[]> {
    return (await this.get(`/api/demo/shop/webhooks?paymentIntent=${payment}`)).items;
  }
}

/** The changes of a payment that succeeds at its first attempt (contracts/events.md). */
export const FIVE_CHANGES = [
  "payment_intent requires_payment_method",
  "payment_intent processing",
  "transaction pending",
  "transaction succeeded",
  "payment_intent succeeded",
];

/** Types without the value appearing in the report: Playwright prints what fill() is given. */
export async function type(field: Locator, value: string) {
  await field.evaluate((input: HTMLInputElement, text) => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(input, text);
    input.dispatchEvent(new Event("input", { bubbles: true }));
  }, value);
}

/** Through the sign-in form; whoever was signed in signs out first. */
export async function signInAs(page: Page, user: User) {
  if (await page.getByTestId("sign-out").isVisible()) await page.getByTestId("sign-out").click();
  await page.getByTestId("username").fill(user);
  await type(page.getByTestId("password"), password(user));
  await page.getByTestId("sign-in").click();
  await expect(page.getByTestId("signed-in-as")).toHaveAttribute("data-username", user);
}

export const paymentRow = (page: Page, payment: string) => page.locator(`[data-testid="payment-row"][data-payment-id="${payment}"]`);

/** A payment's details, read now. */
export async function openPayment(page: Page, payment: string) {
  await page.goto(`/#/payments?id=${payment}`);
  await expect(page.getByTestId("details-id")).toHaveText(payment);
  await page.getByTestId("payments-refresh").click();
  await page.getByTestId("payment-refresh").click();
}

/** Turns a list's pages until the row is there. Each page gets a moment: what it shows may just be being read again. */
export async function findRow(page: Page, rows: Locator, row: Locator, pager: string): Promise<Locator> {
  for (let n = 1; ; n++) {
    await expect(rows.first()).toBeVisible();
    if (await row.waitFor({ timeout: 3000 }).then(() => true, () => false)) return row;
    const next = page.getByTestId(`${pager}-next`);
    if (!(await next.count()) || (await next.isDisabled())) throw new Error(`not in ${pager}, on none of ${n} pages`);
    await next.click();
    await expect(page.getByTestId(`${pager}-page`)).toHaveText(`page ${n + 1}`);
  }
}
