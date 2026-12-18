import { expect, type Page } from "@playwright/test";
import { type } from "./dashboard";
import { SHOP_URL } from "./env";

// The demo shop's checkout page, by the test ids and messages of contracts/card-fields.md. Everything the journeys
// assume about that page is in this file.

export const PAID = "Paid";
export const DECLINED_MESSAGE = "Declined, try another card";
export const UNKNOWN = "We don't know yet; don't pay again, we'll update this page";

export class Shop {
  constructor(readonly page: Page, private readonly onOrder: (payment: string) => void) {}

  get result() {
    return this.page.getByTestId("result");
  }

  private get paymentIntent() {
    return this.page.getByTestId("payment-intent");
  }

  /** Opens the shop. Its page makes an order by itself, or on "new order". */
  async open(): Promise<string> {
    await this.page.goto(SHOP_URL);
    const ready = await expect(this.paymentIntent).toHaveText(/^pi_/, { timeout: 5000 }).then(() => true, () => false);
    if (!ready) return this.newOrder();
    return this.ordered();
  }

  async newOrder(): Promise<string> {
    const before = (await this.paymentIntent.textContent())?.trim() ?? "";
    await this.page.getByTestId("new-order").click();
    await expect.poll(async () => {
      const now = (await this.paymentIntent.textContent())?.trim() ?? "";
      return now.startsWith("pi_") && now !== before;
    }, { message: "a new order has a payment of its own" }).toBe(true);
    return this.ordered();
  }

  private async ordered(): Promise<string> {
    const payment = (await this.paymentIntent.textContent())!.trim();
    this.onOrder(payment);
    return payment;
  }

  async card(number: string) {
    const fields = this.page.frameLocator('[data-testid="card-frame"]');
    await type(fields.getByTestId("card-number"), number);
    await type(fields.getByTestId("card-expiry"), "1230");
    await type(fields.getByTestId("card-cvc"), "123");
  }

  /** Presses Pay, which is enabled once the card fields are ready. Returns when it was pressed. */
  async pressPay(): Promise<number> {
    const pay = this.page.getByTestId("pay");
    await expect(pay).toBeEnabled();
    const pressed = Date.now();
    await pay.click();
    return pressed;
  }

  async pay(number: string): Promise<number> {
    await this.card(number);
    return this.pressPay();
  }
}
