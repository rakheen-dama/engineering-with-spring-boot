// The checks of qa/card-frame, against the real vault: CardFrameBrowserTest runs this with the vault behind
// http://localhost:31100. The shop's page on 31140 is served here. Prints the token it got, alone on the last line.
//   node card-frame.mjs <the app's qa folder, for its Playwright>
import { createServer } from "node:http";
import { createRequire } from "node:module";

const { chromium, expect } = createRequire(process.argv[2] + "/package.json")("@playwright/test");
const SHOP = "http://127.0.0.1:31140", NUMBER = "4242424242424242";
const received = [];

const page = `<!doctype html><title>Shop</title>
<iframe id="card" width="420" height="260" src="http://localhost:31100/v1/elements/card.html?pk=pk_test_demo&parent=${encodeURIComponent(SHOP)}"></iframe>
<iframe id="evil" src="http://localhost:31140/evil"></iframe>
<script>
  const copperbell = "http://localhost:31100", frame = document.getElementById("card");
  window.accepted = []; window.everything = [];
  addEventListener("message", (event) => {
    window.everything.push({ origin: event.origin, data: event.data });
    if (event.origin === copperbell && event.source === frame.contentWindow) window.accepted.push(event.data);
  });
  window.tokenize = (requestId) => frame.contentWindow.postMessage({ type: "copperbell:tokenize", requestId }, copperbell);
</script>`;
const evil = `<!doctype html><script>
  addEventListener("message", () => {
    parent.frames[0].postMessage({ type: "copperbell:tokenize", requestId: "evil" }, "*");
    parent.postMessage({ type: "copperbell:token", requestId: "forged", token: "tok_forged" }, "*");
  });
</script>`;
const shop = createServer(async (request, response) => {
  let body = "";
  for await (const chunk of request) body += chunk;
  received.push({ path: request.url, body });
  response.writeHead(200, { "Content-Type": "text/html" }).end(request.url === "/evil" ? evil : page);
});
await new Promise((resolve, reject) => shop.on("error", reject).listen(31140, resolve));

const browser = await chromium.launch();
try {
  const open = async () => {
    const tab = await browser.newPage();
    const violations = [];
    tab.on("console", (message) => { if (message.type() === "error") violations.push(message.text()); });
    await tab.goto(SHOP);
    const accepted = () => tab.evaluate(() => window.accepted);
    await expect.poll(accepted).toContainEqual({ type: "copperbell:ready" });
    const type = async (number) => {
      const fields = tab.frameLocator("#card");
      await fields.getByTestId("card-number").fill("");
      await fields.getByTestId("card-number").pressSequentially(number);
      await fields.getByTestId("card-expiry").fill("");
      await fields.getByTestId("card-expiry").pressSequentially("1240");
      await fields.getByTestId("card-cvc").fill("123");
    };
    const tokenize = async (requestId) => {
      await tab.evaluate((id) => window.tokenize(id), requestId);
      await expect.poll(accepted).toContainEqual(expect.objectContaining({ requestId }));
      return (await accepted()).find((message) => message.requestId === requestId);
    };
    return { tab, violations, accepted, type, tokenize };
  };

  // A card becomes a token under the vault's own headers, and the shop gets nothing else.
  const first = await open();
  await first.type(NUMBER);
  const answer = await first.tokenize("r1");
  expect(answer).toEqual({ type: "copperbell:token", requestId: "r1", token: expect.stringMatching(/^tok_[0-9A-Za-z]{24}$/),
    card: { brand: "visa", last4: "4242", expMonth: 12, expYear: 2040 } });
  const atTheShop = JSON.stringify([await first.tab.evaluate(() => window.everything), received]);
  expect(atTheShop).toContain(answer.token);
  expect(atTheShop).not.toContain(NUMBER);
  expect(first.violations).toEqual([]);

  // A wrong number is refused by the vault, and marked in the frame.
  const second = await open();
  await second.type("4242424242424241");
  expect(await second.tokenize("wrong")).toMatchObject({ type: "copperbell:error", code: "card-invalid" });
  await expect(second.tab.frameLocator("#card").getByTestId("card-number")).toHaveAttribute("aria-invalid", "true");

  // Another origin gets no token and can't forge one.
  const third = await open();
  await third.type(NUMBER);
  await third.tab.evaluate(() => document.getElementById("evil").contentWindow.postMessage("go", "*"));
  await expect.poll(() => third.tab.evaluate(() => JSON.stringify(window.everything))).toContain("tok_forged");
  await third.tokenize("mine");
  expect((await third.accepted()).map((m) => m.requestId ?? m.type)).toEqual(["copperbell:ready", "mine"]);

  // The same page under another origin gets no fields.
  const other = await browser.newPage();
  const blocked = other.waitForEvent("console", (m) => /frame-ancestors/.test(m.text()));
  await other.goto("http://localhost:31140/");
  await blocked;
  await expect(other.frameLocator("#card").getByTestId("card-number")).toHaveCount(0);

  console.log(answer.token);
} finally {
  await browser.close();
  shop.close();
  shop.closeAllConnections();
}
