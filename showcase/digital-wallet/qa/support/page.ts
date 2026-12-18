import { setTimeout as sleep } from "node:timers/promises";
import { expect, type Locator, type Page } from "@playwright/test";

// Pennywell's pages, by their test ids. Everything the journeys assume about the UI is in this file.

export type Who = { handle: string } | "operator";

/** The account switcher: the page itself while nobody is chosen, else behind the button with the name. */
async function openSwitcher(page: Page) {
  const button = page.getByTestId("acting-as");
  await expect(page.getByTestId("chooser").or(button)).toBeVisible();
  if (await button.isVisible()) await button.click();
  return button;
}

/** Whoever was chosen before. */
export async function actAs(page: Page, who: Who) {
  const button = await openSwitcher(page);
  if (who === "operator") {
    await page.getByTestId("switch-operator").click();
    await expect(button).toHaveAttribute("data-role", "operator");
    return;
  }
  await page.getByTestId("switcher-search").fill(who.handle);
  await page.locator(`[data-testid="switcher-person"][data-handle="${who.handle}"]`).click();
  await expect(button).toHaveAttribute("data-handle", who.handle);
}

export async function openAccount(page: Page, person: { handle: string; name: string; kind: "person" | "shop" }) {
  await openSwitcher(page);
  await page.getByTestId("open-account").click();
  await page.getByTestId("open-handle").fill(person.handle);
  await page.getByTestId("open-name").fill(person.name);
  await page.getByTestId(`open-kind-${person.kind}`).check();
  await page.getByTestId("open-submit").click();
  await expect(page.getByTestId("acting-as")).toHaveAttribute("data-handle", person.handle);
}

export async function link(page: Page, what: "test-card" | "test-card-declined" | "test-bank") {
  await page.getByTestId("link-open").click();
  await page.getByTestId(`link-${what}`).check();
  await page.getByTestId("link-submit").click();
  await expect(page.getByTestId("link-form")).toHaveCount(0);
}

/** An amount on the page, in cents. */
export const cents = async (locator: Locator) => Number(await locator.getAttribute("data-amount"));

export class WalletPage {
  constructor(readonly page: Page) {}

  async open() {
    await this.page.getByTestId("nav-wallet").click();
    await expect(this.balance).toBeVisible();
  }

  get balance() {
    return this.page.getByTestId("balance");
  }

  get onHold() {
    return this.page.getByTestId("on-hold");
  }

  async has(balance: number, timeout?: number) {
    await expect(this.balance, "the balance on the page").toHaveAttribute("data-amount", String(balance), timeout === undefined ? {} : { timeout });
  }

  /** The line of a top-up or cash-out under "Money in and out". */
  funding(id: string) {
    return this.page.getByTestId("latest").locator(`[data-testid="funding-row"][data-id="${id}"]`);
  }

  /** The activity's lines of one top-up or cash-out. */
  movements(reference: string) {
    return this.page.locator(`[data-testid="movement-row"][data-reference="${reference}"]`);
  }

  async fillSend(to: string, amount: string, note?: string) {
    await this.page.getByTestId("send-open").click();
    await this.page.getByTestId("send-to").fill(to);
    await this.page.getByTestId("send-amount").fill(amount);
    if (note) await this.page.getByTestId("send-note").fill(note);
  }

  /** Returns when Send was pressed. */
  async send(to: string, amount: string, note?: string): Promise<number> {
    await this.fillSend(to, amount, note);
    const pressed = Date.now();
    await this.page.getByTestId("send-submit").click();
    return pressed;
  }

  async fillFunding(kind: "top-up" | "cash-out", amount: string, method?: string) {
    await this.page.getByTestId(`${kind}-open`).click();
    if (method) await this.page.getByTestId(`${kind}-method`).selectOption(method);
    await this.page.getByTestId(`${kind}-amount`).fill(amount);
  }

  /** Returns when the button was pressed. */
  async press(kind: "top-up" | "cash-out"): Promise<number> {
    const pressed = Date.now();
    await this.page.getByTestId(`${kind}-submit`).click();
    return pressed;
  }

  /** The top-up or cash-out that the open form made, once it has an answer. */
  async made(kind: "top-up" | "cash-out", timeout = 10_000): Promise<string> {
    const outcome = this.page.getByTestId(`${kind}-result`).getByTestId("outcome");
    await expect(outcome).toBeVisible({ timeout });
    return (await outcome.getAttribute("data-id"))!;
  }

  get outcome() {
    return this.page.getByTestId("outcome");
  }

  async close() {
    await this.page.keyboard.press("Escape");
    await expect(this.page.getByRole("dialog")).toHaveCount(0);
  }
}

export type Fault = "quiet" | "loseNextEvent" | "repeatNextEvent" | "failNextPayout" | "overchargeNextCard";

export class OutsidePage {
  constructor(readonly page: Page) {}

  async open() {
    await this.page.getByTestId("nav-outside").click();
    await expect(this.page.getByTestId("outside-banner")).toContainText("This is not Pennywell.");
  }

  async set(fault: Fault, on: boolean) {
    const control = this.page.getByTestId(`fault-${fault}`);
    await expect(control).toBeEnabled();
    if ((await control.getAttribute("aria-checked")) !== String(on)) {
      await control.click();
      await expect(control).toHaveAttribute("aria-checked", String(on));
      await expect(control, "the network has confirmed it").toBeEnabled();
      await expect(control).toHaveAttribute("aria-checked", String(on));
    }
  }

  async sendLostEvents() {
    const button = this.page.getByTestId("send-lost-events");
    await button.click();
    await expect(button).toBeEnabled({ timeout: 20_000 });
    await expect(this.page.getByTestId("send-lost-error")).toHaveCount(0);
  }

  async show(reference: string) {
    await this.page.getByTestId("records-reference").fill(reference);
    await this.page.getByTestId("records-search").click();
    await expect(this.page.getByTestId("records-all")).toBeVisible();
  }

  record(kind: "charge" | "payout" | "event", reference: string) {
    return this.page.locator(`[data-testid="${kind}"][data-reference="${reference}"]`);
  }
}

export interface Checked {
  outOfBalance: number;
  differing: number;
  total: number;
  onHold: { ledger: number; cashOuts: number };
  unexplained: number;
}

export class BooksPage {
  constructor(readonly page: Page) {}

  async open() {
    await this.page.getByTestId("nav-books").click();
    await expect(this.page.getByTestId("check-now")).toBeVisible();
  }

  /**
   * Presses "Check now" until both checks began after that: one that was under way already may have begun before what it is
   * to find.
   */
  async checkNow(serverNow: () => Promise<number>): Promise<Checked> {
    const button = this.page.getByTestId("check-now");
    const began = (question: string) => this.page.getByTestId(question).getAttribute("data-started-at");
    for (let attempt = 1; attempt <= 5; attempt++) {
      await expect(button).toBeEnabled({ timeout: 40_000 });
      await sleep(1000); // the server tells its time to the second, so this much may be missing
      const since = await serverNow();
      await button.click();
      const fresh = await expect
        .poll(async () => {
          const [ledger, network] = [await began("question-ledger"), await began("question-network")];
          return !!ledger && !!network && Date.parse(ledger) >= since && Date.parse(network) >= since;
        }, { timeout: 15_000 * Math.min(attempt, 2) })
        .toBe(true)
        .then(() => true, () => false);
      if (fresh) return this.read();
    }
    throw new Error("no check of the books began after the button was pressed");
  }

  private async read(): Promise<Checked> {
    const count = async (id: string) => Number(await this.page.getByTestId(id).getAttribute("data-count"));
    const amount = (id: string) => cents(this.page.getByTestId(id));
    return {
      outOfBalance: await count("out-of-balance"),
      differing: await count("differing"),
      total: await amount("total"),
      onHold: { ledger: await amount("on-hold-ledger"), cashOuts: await amount("on-hold-cash-outs") },
      unexplained: await amount("unexplained"),
    };
  }

  answer(question: "ledger" | "on-hold" | "network") {
    return this.page.getByTestId(`question-${question}`);
  }
}
