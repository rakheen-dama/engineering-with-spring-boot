import { readFileSync } from "node:fs";
import path from "node:path";
import { expect, test, type Page } from "@playwright/test";
import { APPROVED } from "../support/cards";
import { SHOP_URL } from "../support/env";
import { DECLINED_MESSAGE, PAID, Shop, UNKNOWN } from "../support/shop";

// support/shop.ts on the demo shop's real page with card-vault's real card fields. No server runs: the browser's calls to
// both origins are answered here, the orders from a script.

const app = path.resolve(import.meta.dirname, "../..");
const read = (file: string) => readFileSync(path.join(app, file), "utf8");
const COPPERBELL = "http://localhost:31100";

async function world(page: Page, outcomes: string[]) {
  const key = JSON.parse(read("contracts/vectors/encrypted-card.json")).publicKey;
  const pays: { token: string; idempotencyKey: string }[] = [];
  let orders = 0;
  let tokens = 0;
  let status = "awaiting_card";
  const order = () => ({ id: `ord_${orders}`, paymentIntent: `pi_${orders}`, amount: 1800, currency: "usd", status, declineCode: null, cardFieldsUrl: `${COPPERBELL}/v1/elements/card.html?pk=pk&parent=${encodeURIComponent(SHOP_URL)}` });
  await page.route(`${COPPERBELL}/**`, async (route) => {
    const name = new URL(route.request().url()).pathname.split("/").pop()!;
    if (name === "key") return route.fulfill({ json: { keyId: "key_test", jwk: key, now: 1797580800 } });
    if (name === "tokens") return route.fulfill({ status: 201, json: { id: `tok_${++tokens}`, card: { brand: "visa", last4: "4242", expMonth: 12, expYear: 2030 } } });
    return route.fulfill({ body: read(`card-vault/src/main/resources/card-vault/elements/${name}`), contentType: { html: "text/html", js: "text/javascript", css: "text/css" }[name.split(".")[1]] });
  });
  await page.route(`${SHOP_URL}/**`, async (route) => {
    const { pathname } = new URL(route.request().url());
    if (pathname === "/") return route.fulfill({ body: read("demo-shop/src/main/resources/shop/checkout.html"), contentType: "text/html" });
    if (pathname === "/orders") {
      orders++;
      status = "awaiting_card";
      return route.fulfill({ status: 201, json: order() });
    }
    if (pathname.endsWith("/pay")) {
      pays.push(route.request().postDataJSON());
      const next = outcomes.shift()!;
      if (next === "dropped") return route.abort("connectionreset");
      status = next;
    } else if (status === "processing") status = outcomes.shift() ?? status; // the page asks again
    return route.fulfill({ json: order() });
  });
  return pays;
}

test("an order, a decline, another card, a new order", async ({ page }) => {
  const pays = await world(page, ["declined", "paid", "paid"]);
  const seen: string[] = [];
  const shop = new Shop(page, (payment) => seen.push(payment));
  expect(await shop.open()).toBe("pi_1");
  await shop.pay(APPROVED);
  await expect(shop.result).toHaveText(DECLINED_MESSAGE);
  await shop.pay(APPROVED);
  await expect(shop.result).toHaveText(PAID);
  expect(await shop.newOrder()).toBe("pi_2");
  await shop.pay(APPROVED);
  await expect(shop.result).toHaveText(PAID);
  expect(seen).toEqual(["pi_1", "pi_2"]);
  expect(new Set(pays.map((p) => p.idempotencyKey)).size).toBe(3);
});

test("a dropped answer: Pay again sends the same token and key (J3)", async ({ page }) => {
  const pays = await world(page, ["dropped", "paid"]);
  const shop = new Shop(page, () => {});
  await shop.open();
  await shop.pay(APPROVED);
  await expect.poll(() => pays.length).toBe(1);
  await shop.pressPay();
  await expect(shop.result).toHaveText(PAID);
  expect(pays[1]).toEqual(pays[0]);
});

test("nobody knows, then the page updates itself (J4, J5)", async ({ page }) => {
  await world(page, ["processing", "paid"]);
  const shop = new Shop(page, () => {});
  await shop.open();
  await shop.pay(APPROVED);
  await expect(shop.result).toHaveText(UNKNOWN);
  await expect(shop.result).toHaveText(PAID);
});
