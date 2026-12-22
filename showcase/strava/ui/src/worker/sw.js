// Fellmark's service worker: it keeps the page and its files, so that the app opens without a signal. Nothing else, and
// never /api: what isn't in FILES goes to the network as if this weren't here. The build fills in the two names below
// (vite.config.ts).
const VERSION = "__VERSION__";
const FILES = __FILES__;

const PREFIX = "fellmark-";
const CACHE = PREFIX + VERSION;

/** All of one version, or none of it: a file answered by another version's server would break every page opened from here. */
async function keep() {
  const answers = await Promise.all(FILES.map(async (file) => {
    const response = await fetch(file, { cache: "no-cache", credentials: "omit" });
    const isPage = (response.headers.get("Content-Type") ?? "").includes("text/html");
    if (!response.ok || response.redirected || isPage !== (file === "/")) throw new Error(`${file} isn't what it should be`);
    return [file, response];
  }));
  const page = await answers.find(([file]) => file === "/")[1].clone().text();
  if (!FILES.filter((file) => /^\/assets\/index-.*\.(js|css)$/.test(file)).every((file) => page.includes(file))) throw new Error("the page is of another version");
  const cache = await caches.open(CACHE);
  await Promise.all(answers.map(([file, response]) => cache.put(file, response)));
}

self.addEventListener("install", (event) => event.waitUntil(keep().then(() => self.skipWaiting())));

// Pages that are open go on with what they have in memory. The version before this one is kept too: a page of it may be
// loading its files at this very moment.
self.addEventListener("activate", (event) => event.waitUntil((async () => {
  const older = (await caches.keys()).filter((name) => name.startsWith(PREFIX) && name !== CACHE);
  await Promise.all(older.slice(0, -1).map((name) => caches.delete(name)));
  await self.clients.claim();
})()));

self.addEventListener("fetch", (event) => {
  const { request } = event;
  const url = new URL(request.url);
  if (request.method !== "GET" || url.origin !== self.location.origin || url.pathname === "/api" || url.pathname.startsWith("/api/")) return;
  if (request.mode === "navigate") {
    // The screens' addresses: all of them are the page. Swagger's are its own.
    if (/^\/(|feed|boards|friends|follow\/[^/]+|activities\/[^/]+\/[^/]+)\/?$/.test(url.pathname)) event.respondWith(kept("/", request, CACHE));
  } else if (FILES.includes(url.pathname) || url.pathname.startsWith("/assets/")) event.respondWith(kept(url.pathname, request));
});

/** From the cache first: it opens at once where the signal is poor, and the page and its files are always of one version. */
async function kept(file, request, cacheName) {
  const found = await caches.match(file, cacheName ? { cacheName } : undefined);
  return found ?? fetch(request);
}
