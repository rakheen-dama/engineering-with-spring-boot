import { chmodSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import path from "node:path";
import { expect, test, type APIRequestContext } from "@playwright/test";
import { by } from "../support/api";
import { clusterSecret, inPostgres, whereIs } from "../support/cluster";
import { parseEnv } from "../support/env";
import { service } from "../support/infra";
import { freshHandle, Someone } from "../support/people";
import { networkSignature, wrong } from "../support/signing";
import { accountOf, checked, deadlocks, number, paymentsBetween, shopBooks } from "../support/stack";
import { atOnce } from "../support/together";
import { World } from "../support/world";

const MOCK = "http://127.0.0.1:31192";

test("the network's signature is the contract's, and a wrong one differs in one digit", () => {
  const vector = JSON.parse(readFileSync(path.resolve(import.meta.dirname, "../../contracts/vectors/network-signature.json"), "utf8"));
  const signed = networkSignature(vector.secret, vector.body, vector.timestamp);
  expect(signed).toBe(vector.cases[0].header);
  const forged = wrong(signed);
  expect(forged).toMatch(/^t=\d+,v1=[0-9a-f]{64}$/);
  expect([...forged].filter((c, i) => c !== signed[i])).toHaveLength(1);
});

test("at once: every request is up to its last byte before any is complete", async () => {
  const log: string[] = [];
  const server = createServer(async (request, response) => {
    log.push("began");
    let body = "";
    for await (const chunk of request) body += chunk;
    log.push("complete");
    response.writeHead(201, { "X-Trace-Id": "t", "Content-Type": "application/json" }).end(JSON.stringify({ got: JSON.parse(body), key: request.headers["idempotency-key"] }));
  });
  await new Promise<void>((r) => server.listen(0, "127.0.0.1", r));
  try {
    const url = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
    const answers = await atOnce(Array.from({ length: 20 }, (_, n) => ({ method: "POST", path: "/api/transfers", headers: { "Idempotency-Key": `k${n}` }, body: { n, note: "é" } })), url);
    expect(log.slice(0, 20)).toEqual(Array(20).fill("began"));
    expect(answers.map((a) => [a.status, a.body.got.n, a.body.key, a.traceId])).toEqual(Array.from({ length: 20 }, (_, n) => [201, n, `k${n}`, "t"]));
  } finally {
    server.close();
    server.closeAllConnections();
  }
  await expect(atOnce([{ method: "POST", path: "/", headers: {}, body: {} }], "http://127.0.0.1:1"), "nobody there").rejects.toThrow(/ECONNREFUSED/);
});

test("by(): the answer has to be there by the deadline", async () => {
  let asked = 0;
  expect(await by(Date.now() + 2000, "the third answer", async () => (++asked === 3 ? "yes" : null), 10)).toBe("yes");
  const began = Date.now();
  expect(await by(began + 900, "just in time, between two questions", async () => Date.now() - began > 700, 1000)).toBe(true);
  await expect(by(Date.now() + 100, "nothing", async () => null, 10)).rejects.toThrow("not in time");
  await expect(by(Date.now() + 50, "a late answer", () => new Promise<string>((r) => setTimeout(() => r("late"), 120)), 10)).rejects.toThrow("not in time");
  await expect(by(Date.now() + 100, "an error", async () => { throw new Error("502"); }, 10)).rejects.toThrow("last error: Error: 502");
});

test("handles are fresh and valid, only ids and handles go into SQL, and .env is read as it is written", () => {
  for (const name of ["Ada", "Chloe's Café", "The Bean Merchants of Rotterdam"]) expect(freshHandle(name)).toMatch(/^[a-z0-9-]{3,30}$/);
  expect(freshHandle("Ada")).not.toBe(freshHandle("Ada"));
  for (const good of ["co_0123456789abcdefABCDEFgh", "ada-0f", "acc_1", "sys:on-hold"]) expect(checked(good)).toBe(good);
  for (const bad of ["", "a'b", "x; DROP TABLE y", "a b", "--"]) expect(() => checked(bad)).toThrow("neither an id nor a handle");
  expect(parseEnv("# A=1\nB_C=x=y\n\n# D=\nE=")).toEqual({ B_C: "x=y", E: "" });
});

test("docker is called by the contract's names", () => {
  // A docker that only writes down how it was called.
  const bin = test.info().outputPath("bin");
  const calls = path.join(bin, "calls.txt");
  mkdirSync(bin, { recursive: true });
  writeFileSync(path.join(bin, "docker"), `#!/bin/sh
printf '%s\\n' "$*" | tr '\\n' ' ' >> '${calls}'; echo >> '${calls}'
case "$*" in
  *pg_stat_database*) echo 3 ;;
  *keysUsedTwice*|*"AS twice"*) printf '7\\t7\\t0\\t7\\t7\\n' ;;
  *"count(DISTINCT"*) printf '200\\t200\\n' ;;
  *"handle = 'nobody'"*) ;;
  *"FROM accounts"*) echo acc_1 ;;
  *broken*) echo 'ERROR: no' >&2; exit 1 ;;
esac
`);
  chmodSync(path.join(bin, "docker"), 0o755);
  const before = process.env.PATH;
  process.env.PATH = `${bin}:${before}`;
  try {
    expect(deadlocks()).toBe(3);
    expect(accountOf("ada-1")).toBe("acc_1");
    expect(() => accountOf("nobody")).toThrow("no account");
    expect(paymentsBetween("ada-1", "ben-1")).toEqual({ movements: 200, keys: 200 });
    expect(shopBooks("cafe-1")).toEqual({ movements: 7, received: 7, keysUsedTwice: 0, balance: 7, customersLost: 7 });
    expect(() => number("wallet", "SELECT broken")).toThrow("ERROR: no");
    expect(() => number("funding", "SELECT nothing")).toThrow("not one number");
    const wallet = service("digital-wallet", "wallet-service");
    wallet.stop();
    wallet.kill();
    wallet.start();
  } finally {
    process.env.PATH = before;
  }
  const called = readFileSync(calls, "utf8");
  expect(called).toContain("exec showcase-digital-wallet-postgres-1 psql -U postgres -d wallet");
  for (const how of ["stop -t 30", "kill", "start"]) expect(called).toContain(`${how} showcase-digital-wallet-wallet-service-1`);
});

test("kubectl is called with its context and namespace, and each secret is looked up where the chart puts it", () => {
  const bin = test.info().outputPath("bin");
  const calls = path.join(bin, "calls.txt");
  mkdirSync(bin, { recursive: true });
  writeFileSync(path.join(bin, "kubectl"), `#!/bin/sh
echo "$*" >> '${calls}'
case "$*" in *pennywell-callers*) ;; *) printf czNjcmV0 ;; esac
`);
  chmodSync(path.join(bin, "kubectl"), 0o755);
  const before = process.env.PATH;
  process.env.PATH = `${bin}:${before}`;
  try {
    expect(clusterSecret("NETWORK_WEBHOOK_SECRET")).toBe("s3cret");
    expect(clusterSecret("NOBODYS_TOKEN"), "not there").toBeUndefined();
  } finally {
    process.env.PATH = before;
  }
  const where = "--context k3d-showcase -n showcase-digital-wallet";
  expect(readFileSync(calls, "utf8").trim().split("\n")).toEqual([`${where} get secret pennywell-network -o jsonpath={.data.NETWORK_WEBHOOK_SECRET}`, `${where} get secret pennywell-callers -o jsonpath={.data.NOBODYS_TOKEN}`]);
  expect(whereIs("WALLET_OWNER_DB_PASSWORD")).toEqual({ secret: "pennywell-db-wallet-owner", key: "password" });
  expect(inPostgres("psql").join(" ")).toBe(`${where} exec service/digital-wallet-pg-rw -c postgres -- psql`);
});

test.describe("the people and the outside world, against the canned answers", () => {
  let request: APIRequestContext;
  test.beforeAll(async ({ playwright }) => {
    request = await playwright.request.newContext({ baseURL: MOCK });
  });
  test.afterAll(() => request.dispose());

  test("a person opens, tops up, pays, and is told", async () => {
    const [ada, ben] = [await Someone.open(request, "Ada"), await Someone.open(request, "Ben")];
    expect((await Someone.find(request, ada.handle)).who.userId).toBe(ada.who.userId);
    await ada.topUp(5000);
    expect(await ada.balance()).toBe(5000);
    const movement = await ada.pay(ben, 700, "lunch");
    expect((await ben.notifications()).map((n) => n.movementId)).toEqual([movement]);
    const one = ada.prepareTransfer(ben, 300);
    const answers = await atOnce(Array(5).fill(one), MOCK);
    expect(answers.map((a) => a.status).sort()).toEqual([200, 200, 200, 200, 201]);
    expect([await ada.balance(), await ben.balance()]).toEqual([4000, 1000]);
    for (let i = 0; i < 101; i++) await ada.transfer(ben, 1);
    expect(await ada.movements(), "every page").toHaveLength(104);
  });

  test("a cash-out is in progress until it ends, and the network has its payout", async () => {
    const ada = await Someone.open(request, "Ada");
    await ada.topUp(1000);
    const made = await (await ada.send(await ada.prepareCashOut(400))).json();
    expect(await ada.inProgress()).toEqual([`${made.id} sent`]);
    const world = new World(request);
    expect(await world.payouts(made.id)).toHaveLength(1);
    await by(Date.now() + 10_000, "it has ended", async () => (await ada.inProgress()).length === 0);
    expect(await ada.story(made.id)).toEqual(["cash_out_hold", "cash_out_paid"]);
    expect(await world.runsUnderWay()).toEqual([]);
  });
});
