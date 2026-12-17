import { expect, type Page } from "@playwright/test";
import { Api, eventually } from "./api";

// Hookline's own QA helpers: navigation, the demo merchant's controls through the UI, and a clean start.

export const ACCOUNTS = ["acct_demo", "acct_other"] as const;
export const HOOKS = ["shop", "other"] as const;
export const ALL_TYPES = ["order.created", "order.paid", "order.shipped"];

export async function open(page: Page, screen: string, account = "acct_demo") {
  await page.goto(`/#/${screen}`);
  await page.getByTestId("account-switcher").selectOption(account);
}

/**
 * Isolates a journey from the ones before it: disables every endpoint of both accounts (so no earlier endpoint
 * receives this journey's events) and resets both demo-merchant hooks (no rules, no secrets, empty request log).
 */
export async function freshStart(api: Api) {
  for (const account of ACCOUNTS) {
    for (const e of await api.get<any[]>(`/api/accounts/${account}/endpoints`)) {
      if (e.status !== "DISABLED") await api.post(`/api/accounts/${account}/endpoints/${e.id}/disable`);
    }
  }
  for (const hook of HOOKS) {
    await api.put(`/api/demo-merchant/hooks/${hook}/behaviour`, { rules: [], refuseChallenge: false });
    await api.put(`/api/demo-merchant/hooks/${hook}/secrets`, { secrets: [] });
    await api.call("DELETE", `/api/demo-merchant/hooks/${hook}/requests`);
  }
}

/** "Connect demo merchant" on the Endpoints screen; returns the new endpoint's id once delivery-service has it. */
export async function connectDemoMerchant(page: Page, api: Api, account: string, hook: string, types = ALL_TYPES): Promise<string> {
  await open(page, "endpoints", account);
  for (const t of ALL_TYPES) {
    const box = page.getByTestId(`event-type-${t}`);
    if ((await box.getAttribute("data-state")) === "checked" !== types.includes(t)) await box.click();
  }
  await page.getByTestId("demo-hook-input").fill(hook);
  await page.getByTestId("connect-demo-merchant").click();
  await expect(page.getByTestId("secret-once")).toBeVisible();
  const id = await selectedEndpointId(page);
  // Normally well under a second; up to the consumer's session timeout (10 s) plus a rebalance right after a crash.
  await eventually(async () => (await health(api, account, id))?.replicaVersion >= 1, 30_000, "delivery-service has the endpoint");
  return id;
}

async function selectedEndpointId(page: Page): Promise<string> {
  const row = page.locator('[data-testid="endpoint-row"][data-selected="true"]');
  await expect(row).toHaveCount(1);
  return (await row.getAttribute("data-endpoint-id"))!;
}

export async function health(api: Api, account: string, endpointId: string) {
  return (await api.get<any[]>(`/api/accounts/${account}/endpoint-health`)).find((h) => h.endpointId === endpointId);
}

export interface RuleInput {
  action: "fail" | "hold";
  status?: number;
  times?: number;
  type?: string;
  retryAfter?: number;
}

/** Opens the Demo merchant screen on a hook, once that hook's settings have loaded. */
export async function openHook(page: Page, hook: string) {
  await page.goto("/#/demo-merchant");
  await page.getByTestId("hook-name").fill(hook);
  await expect(page.getByTestId("merchant")).toHaveAttribute("data-hook", hook);
}

/** Adds a fault rule to a hook through the Demo merchant screen. */
export async function addRule(page: Page, hook: string, rule: RuleInput) {
  await openHook(page, hook);
  await page.getByTestId("rule-action").selectOption(rule.action);
  await page.getByTestId("rule-status").fill(rule.status ? String(rule.status) : "");
  await page.getByTestId("rule-times").fill(rule.times ? String(rule.times) : "");
  await page.getByTestId("rule-type").selectOption(rule.type ?? "");
  await page.getByTestId("rule-retry-after").fill(rule.retryAfter !== undefined ? String(rule.retryAfter) : "");
  const before = await page.getByTestId("rule").count();
  await page.getByTestId("add-rule").click();
  await expect(page.getByTestId("rule")).toHaveCount(before + 1);
}

export async function clearRules(page: Page, hook: string) {
  await openHook(page, hook);
  await page.getByTestId("clear-rules").click();
  await expect(page.getByTestId("rule")).toHaveCount(0);
}

export async function setRefuseChallenge(page: Page, hook: string, refuse: boolean) {
  await openHook(page, hook);
  const toggle = page.getByTestId("refuse-challenge");
  await expect(toggle).toBeVisible();
  if (((await toggle.getAttribute("data-state")) === "checked") !== refuse) await toggle.click();
  await expect(toggle).toHaveAttribute("data-state", refuse ? "checked" : "unchecked");
}

export async function requests(api: Api, hook: string): Promise<any[]> {
  return api.get(`/api/demo-merchant/hooks/${hook}/requests?limit=500`);
}

export async function createOrder(api: Api, account: string, amountCents: number): Promise<string> {
  return (await api.post(`/api/accounts/${account}/orders`, { amountCents })).id;
}

/** Creates an order through the Store screen and returns its id. */
export async function createOrderInUi(page: Page, account: string, amountCents: number): Promise<string> {
  await open(page, "store", account);
  const before = new Set(await page.getByTestId("order-row").evaluateAll((rows) => rows.map((r) => r.getAttribute("data-order-id"))));
  await page.getByTestId("order-amount").fill(String(amountCents));
  await page.getByTestId("create-order").click();
  const row = await eventually(async () => {
    for (const id of await page.getByTestId("order-row").evaluateAll((rows) => rows.map((r) => r.getAttribute("data-order-id")))) {
      if (id && !before.has(id)) return id;
    }
    return undefined;
  }, 10_000, "the new order shows");
  return row;
}

export async function deliveriesOf(api: Api, account: string, query: string): Promise<any[]> {
  return (await api.get(`/api/accounts/${account}/deliveries?limit=200&${query}`)).items;
}
