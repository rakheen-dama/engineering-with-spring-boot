import type { CDPSession, Page, Request } from "@playwright/test";
import { DOOR_URL, EDGE_URL } from "./env.ts";

// What one page asked the network for, as Chrome itself saw it. An address of the door is a permission: only the draft and the part are kept.

export interface Asked {
  to: "door" | "edge" | "elsewhere";
  method: string;
  /** Path for the app and others, file below media/<draft>/ for the edge, empty for the door. */
  file: string;
  draft: string;
  part: number;
  status?: number;
  cache?: string;
  /** Chrome had it already, and asked nobody. */
  local: boolean;
  /** Bytes of the request's body, and of the answer as they came over the wire. */
  sent: number;
  got: number;
  failed: boolean;
}

/** A request that had a body, or a message over a socket. */
export interface Body {
  to: "door" | "elsewhere";
  method: string;
  address: string;
  draft: string;
  part: number;
  bytes: number;
}

export class Traffic {
  readonly asked: Asked[] = [];
  private readonly byId = new Map<string, Asked>();
  private readonly early = new Map<string, number>();
  private readonly cdp: CDPSession;
  private readonly page: Page;
  private readonly all: Promise<Body>[] = [];

  private constructor(page: Page, cdp: CDPSession) {
    [this.page, this.cdp] = [page, cdp];
  }
  static async of(page: Page): Promise<Traffic> {
    const traffic = new Traffic(page, await page.context().newCDPSession(page));
    await traffic.listen();
    return traffic;
  }

  private async listen() {
    // Chrome's account above is of the page alone. Playwright hears of its workers, too.
    this.page.context().on("request", (r) => void (/^https?:/.test(r.url()) && this.all.push(bodyOf(r))));
    this.page.on("websocket", (socket) => socket.on("framesent", ({ payload }) => void this.all.push(Promise.resolve({ to: "elsewhere", method: "message", address: socket.url().split("?")[0], draft: "", part: 0, bytes: Buffer.byteLength(payload) }))));
    this.cdp.on("Network.requestWillBeSent", ({ requestId, request, redirectResponse }) => {
      if (!/^https?:/.test(request.url) || (redirectResponse && this.byId.has(requestId))) return;
      const url = new URL(request.url);
      const door = url.origin === DOOR_URL && /\/uploads\/([0-9a-f-]{36})$/.exec(url.pathname);
      const edge = url.origin === EDGE_URL && /^\/media\/([0-9a-f-]{36})\/(.+)$/.exec(url.pathname);
      const asked: Asked = {
        to: url.origin === DOOR_URL ? "door" : edge ? "edge" : "elsewhere", method: request.method, draft: (door || edge || [])[1] ?? "", file: edge ? edge[2] : door ? "" : `${url.origin}${url.pathname}`,
        part: door ? Number(url.searchParams.get("partNumber")) : 0, local: false, sent: this.early.get(requestId) ?? 0, got: 0, failed: false,
      };
      this.byId.set(requestId, asked);
      this.asked.push(asked);
    });
    this.cdp.on("Network.requestWillBeSentExtraInfo", ({ requestId, headers }) => {
      const length = Number(header(headers, "content-length") ?? 0);
      const asked = this.byId.get(requestId);
      if (asked) asked.sent = Math.max(asked.sent, length);
      else this.early.set(requestId, length); // the two may come in either order
    });
    this.cdp.on("Network.requestServedFromCache", ({ requestId }) => this.later(requestId, (a) => (a.local = true)));
    this.cdp.on("Network.responseReceived", ({ requestId, response }) =>
      this.later(requestId, (a) => {
        [a.status, a.cache] = [response.status, header(response.headers, "x-cache-status")];
        if (response.fromDiskCache || response.fromPrefetchCache || response.fromServiceWorker) a.local = true;
      }));
    this.cdp.on("Network.loadingFinished", ({ requestId, encodedDataLength }) => this.later(requestId, (a) => (a.got = encodedDataLength)));
    this.cdp.on("Network.loadingFailed", ({ requestId }) => this.later(requestId, (a) => (a.failed = true)));
    await this.cdp.send("Network.enable");
  }
  private later(id: string, change: (asked: Asked) => void) {
    const asked = this.byId.get(id);
    if (asked) change(asked);
  }

  /** Everything that was sent from this browser context with a body, by the page or a worker of its own. */
  bodies = async (): Promise<Body[]> => (await Promise.all(this.all)).filter((b) => b.bytes > 0);
  /** Workers that belong to no page, by kind: nobody hears what they send. */
  async unseen(): Promise<string[]> {
    const browser = await this.page.context().browser()!.newBrowserCDPSession();
    const { targetInfos } = await browser.send("Target.getTargets");
    await browser.detach();
    return targetInfos.filter((t) => /shared_worker|service_worker/.test(t.type) && /^https?:|^blob:/.test(t.url)).map((t) => t.type);
  }

  parts = (draft: string) => this.asked.filter((a) => a.to === "door" && a.draft === draft && a.method === "PUT");
  /** The pictures of a post that this page got from the edge. */
  pictures = (draft: string) => this.asked.filter((a) => a.to === "edge" && a.draft === draft && /^\d+\.(webp|jpg)$/.test(a.file) && a.method === "GET");
}
async function bodyOf(request: Request): Promise<Body> {
  const url = new URL(request.url());
  const [door, draft] = [url.origin === DOOR_URL, /\/uploads\/([0-9a-f-]{36})$/.exec(url.pathname)?.[1] ?? ""];
  // What Chrome said it sends; a body that was made by the script is there itself.
  const said = Number((await request.allHeaders().catch(() => ({}) as Record<string, string>))["content-length"] ?? 0);
  return { to: door ? "door" : "elsewhere", method: request.method(), address: `${url.origin}${url.pathname}`, draft, part: Number(url.searchParams.get("partNumber") ?? 0), bytes: Math.max(said, request.postDataBuffer()?.length ?? 0) };
}
const header = (headers: Record<string, string>, name: string) => Object.entries(headers).find(([k]) => k.toLowerCase() === name)?.[1];
