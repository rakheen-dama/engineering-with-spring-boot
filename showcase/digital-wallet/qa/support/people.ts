import { randomBytes } from "node:crypto";
import { expect, type APIRequestContext, type APIResponse } from "@playwright/test";
import { Api, by } from "./api";
import type { Prepared } from "./together";

// The people of a journey, each with an API client that acts as them.

export const OPEN = ["pending", "requested", "on_hold", "sent", "unconfirmed"];

/** Fresh for every run: handles are unique for good. */
export const freshHandle = (name: string) => `${name.toLowerCase().replace(/[^a-z0-9]+/g, "-").slice(0, 18)}-${randomBytes(5).toString("hex")}`;
export const freshKey = (what = "qa") => `${what}-${randomBytes(12).toString("hex")}`;

export interface PersonToActAs {
  userId: string;
  handle: string;
  name: string;
  kind: "person" | "shop";
}

export class Operator extends Api {
  protected override headers() {
    return { "X-Acting-As": "operator" };
  }
}

export class Someone extends Api {
  readonly handle: string;
  readonly name: string;

  constructor(request: APIRequestContext, readonly who: PersonToActAs) {
    super(request);
    this.handle = who.handle;
    this.name = who.name;
  }

  protected override headers() {
    return { "X-Acting-As": this.who.userId };
  }

  static async open(request: APIRequestContext, name: string, kind: "person" | "shop" = "person"): Promise<Someone> {
    return new Someone(request, await new Api(request).post<PersonToActAs>("/api/people", { handle: freshHandle(name), name, kind }));
  }

  /** Somebody who opened their account on the page. */
  static async find(request: APIRequestContext, handle: string): Promise<Someone> {
    const { items } = await new Api(request).get<{ items: PersonToActAs[] }>(`/api/switcher/people?q=${handle}`);
    expect(items[0]?.handle).toBe(handle);
    return new Someone(request, items[0]);
  }

  // ── what they have ──
  wallet(): Promise<{ balance: number; onHold: number }> {
    return this.get("/api/wallet");
  }

  async balance(): Promise<number> {
    return (await this.wallet()).balance;
  }

  /** Every page of a list, newest first. */
  async all<T = any>(path: string): Promise<T[]> {
    const items: T[] = [];
    let cursor: string | null = null;
    do {
      const page: { items: T[]; nextCursor: string | null } = await this.get(`${path}?limit=100${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ""}`);
      items.push(...page.items);
      cursor = page.nextCursor;
    } while (cursor);
    return items;
  }

  movements(): Promise<any[]> {
    return this.all("/api/movements");
  }

  /** The kinds of movement a top-up or cash-out has made, in the order they happened. */
  async story(reference: string): Promise<string[]> {
    return (await this.movements()).filter((m) => m.reference === reference).map((m) => m.kind).reverse();
  }

  notifications(): Promise<any[]> {
    return this.all("/api/notifications");
  }

  // ── paying ──
  /** A request to send as it is, later or at once with others. */
  prepare(path: string, body: unknown, key?: string): Prepared {
    return { method: "POST", path, headers: { ...this.headers(), ...(key === undefined ? {} : { "Idempotency-Key": key }) }, body };
  }

  prepareTransfer(to: Someone, amount: number, key = freshKey(), note?: string): Prepared {
    return this.prepare("/api/transfers", { to: to.handle, amount, ...(note === undefined ? {} : { note }) }, key);
  }

  send(prepared: Prepared): Promise<APIResponse> {
    return this.call(prepared.method, prepared.path, prepared.body, prepared.headers);
  }

  transfer(to: Someone, amount: number, key?: string, note?: string): Promise<APIResponse> {
    return this.send(this.prepareTransfer(to, amount, key, note));
  }

  /** Pays, which must work; returns the movement's id. */
  async pay(to: Someone, amount: number, note?: string): Promise<string> {
    const answer = await this.transfer(to, amount, undefined, note);
    expect(answer.status(), await answer.text()).toBe(201);
    return (await answer.json()).movement.id;
  }

  // ── money in and out ──
  async link(testToken: "test-card" | "test-card-declined" | "test-bank"): Promise<string> {
    return (await this.post("/api/payment-methods", { testToken })).id;
  }

  async prepareCashOut(amount: number, key = freshKey()): Promise<Prepared> {
    return this.prepare("/api/cash-outs", { paymentMethodId: await this.link("test-bank"), amount }, key);
  }

  topUpNow(id: string): Promise<any> {
    return this.get(`/api/top-ups/${id}`);
  }

  cashOutNow(id: string): Promise<any> {
    return this.get(`/api/cash-outs/${id}`);
  }

  async startTopUp(amount: number, key = freshKey()): Promise<any> {
    const answer = await this.send(this.prepare("/api/top-ups", { paymentMethodId: await this.link("test-card"), amount }, key));
    expect(answer.status(), await answer.text()).toBe(202);
    return answer.json();
  }

  /** Tops up and waits for the money. */
  async topUp(amount: number): Promise<void> {
    const { id } = await this.startTopUp(amount);
    await by(Date.now() + 45_000, `${this.name}'s top-up of ${amount} is credited`, async () => {
      const { status } = await this.topUpNow(id);
      if (status !== "credited" && status !== "pending") throw new Error(`it is ${status}`);
      return status === "credited";
    });
  }

  async inProgress(): Promise<string[]> {
    const all = [...(await this.all("/api/top-ups")), ...(await this.all("/api/cash-outs"))];
    return all.filter((x) => OPEN.includes(x.status)).map((x) => `${x.id} ${x.status}`);
  }
}
