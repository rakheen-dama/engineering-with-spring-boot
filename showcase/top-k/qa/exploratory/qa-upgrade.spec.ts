// The independent QA: somebody has had Dueslip's page open before, and then a new build is put in its place. (Or: another showcase app was at
// this address before: they all live at localhost:31100.) A small proxy plays the build of before: the same headers, another page, and that page's
// own ETag if the gateway makes it from the content (an MD5).
import { test, expect } from "@playwright/test";
import { createHash } from "node:crypto";
import { createServer, request } from "node:http";

const tag = (page: Buffer) => `"${createHash("md5").update(page).digest("hex")}"`;

for (const kept of [true, false])
  test(`after an upgrade the new page comes${kept ? "" : ", also if the browser has thrown the old script away"}`, async ({ browser }) => {
    let old = true; const asked: string[] = [];
    const proxy = createServer((q, a) => {
      if (q.url === "/assets/index-OLDBUILD.js") { const there = old; asked.push(`${q.url} ${there ? 200 : 404}`); a.writeHead(there ? 200 : 404, { "Content-Type": "text/javascript", "Cache-Control": kept ? "max-age=31536000, public, immutable" : "no-store" }); return void a.end(there ? 'document.body.innerHTML = "<h1>THE BUILD OF BEFORE</h1>"' : ""); }
      const up = request({ host: "127.0.0.1", port: 31100, path: q.url, method: q.method, headers: { ...q.headers, host: "127.0.0.1:31100", "accept-encoding": "identity" } }, (r) => {
        const parts: Buffer[] = []; r.on("data", (d) => parts.push(d)).on("end", () => {
          let body = Buffer.concat(parts); const headers = { ...r.headers }; if (q.url === "/") asked.push(`/ (If-Modified-Since: ${q.headers["if-modified-since"] ?? "none"}) ${r.statusCode}`);
          if (old && q.url === "/" && r.statusCode === 200) {
            const made = headers.etag === tag(body); // from the content: then the other page has another one. Made from anything else, it stays
            body = Buffer.from(body.toString().replace(/\/assets\/index-[^"]+\.js/, "/assets/index-OLDBUILD.js").replace(/<link rel="stylesheet"[^>]*>/, "")); headers["content-length"] = String(body.length);
            if (made) headers.etag = tag(body);
          }
          a.writeHead(r.statusCode!, headers); a.end(body);
        });
      }); q.pipe(up);
    }).listen(31195, "127.0.0.1");
    try {
      const context = await browser.newContext(), page = await context.newPage(); const look = async () => { await page.waitForTimeout(2500); return (await page.locator("body").innerText()).replace(/\s+/g, " ").slice(0, 80) || "(an empty page)"; };
      await page.goto("http://127.0.0.1:31195/"); expect(await look()).toContain("THE BUILD OF BEFORE");
      old = false; // the new build is up
      await page.goto("about:blank"); await page.goto("http://127.0.0.1:31195/"); const visited = await look(); await page.reload(); const reloaded = await look();
      console.log(`    visited again: ${visited}\n    reloaded: ${reloaded}\n    ${asked.join("\n    ")}`);
      expect(visited, "the new build's page").toContain("Dueslip"); await context.close();
    } finally { proxy.closeAllConnections(); proxy.close(); }
  });
