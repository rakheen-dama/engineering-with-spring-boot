import { Api } from "./api";

// The stand-in for the outside world: its faults, what the network recorded, and its crowd.

export const NO_FAULTS = { quiet: false, loseNextEvent: false, repeatNextEvent: false, failNextPayout: false, overchargeNextCard: false };

export interface Run {
  id: string;
  kind: string;
  state: "preparing" | "paying" | "finishing" | "done" | "failed";
  startedAt: string;
  firstPaymentAt: string | null;
  endedAt: string | null;
  error: string | null;
  told: Record<"payments" | "paid" | "paidAmount" | "repeated" | "refused" | "failed" | "waiting" | "givenUp" | "retries", number>;
  ledger: { received: number; agrees: boolean } | null;
}

export class World extends Api {
  faults(): Promise<typeof NO_FAULTS & { lostEvents: number }> {
    return this.get("/api/demo/network/faults");
  }

  set(faults: Partial<typeof NO_FAULTS>) {
    return this.put("/api/demo/network/faults", faults);
  }

  records(reference?: string): Promise<{ charges: any[]; payouts: any[]; events: any[] }> {
    return this.get(`/api/demo/network/records${reference ? `?reference=${reference}` : ""}`);
  }

  async payouts(reference: string): Promise<any[]> {
    return (await this.records(reference)).payouts;
  }

  run(id: string): Promise<Run> {
    return this.get(`/api/demo/crowd/runs/${id}`);
  }

  async runsUnderWay(): Promise<string[]> {
    const { items } = await this.get<{ items: Run[] }>("/api/demo/crowd/runs");
    return items.filter((r) => !["done", "failed"].includes(r.state)).map((r) => `${r.id} ${r.state}`);
  }
}
