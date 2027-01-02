import { connect, createServer, type Server, type Socket } from "node:net";
import type { AddressInfo } from "node:net";
import { direct, DOOR_URL } from "./env.ts";

// The cable between one browser and the upload door, which a journey can cut: a TCP relay on this machine. The page and its addresses know nothing of it.

export class Cable {
  /** Parts whose first half has gone through and whose second half never will. */
  readonly halfWay = new Set<number>();
  private readonly server: Server;
  private readonly sockets = new Set<Socket>();
  private readonly lastWhole: number;
  private isCut = false;

  /** Parts with higher numbers than `lastWhole` get stuck half way. */
  static async laid(lastWhole: number): Promise<Cable> {
    const cable = new Cable(lastWhole);
    await new Promise<void>((ok) => cable.server.listen(0, "127.0.0.1", ok));
    return cable;
  }
  private constructor(lastWhole: number) {
    this.lastWhole = lastWhole;
    this.server = createServer((browser) => this.plug(browser));
  }
  /** For Chrome: whoever goes to the door goes through here. */
  get argument() {
    return `--host-resolver-rules=MAP ${new URL(DOOR_URL).host} 127.0.0.1:${(this.server.address() as AddressInfo).port}`;
  }

  private plug(browser: Socket) {
    if (this.isCut) return browser.destroy();
    const { to } = direct(DOOR_URL);
    const door = connect(Number(to.port || 80), to.hostname);
    for (const [socket, other] of [[browser, door], [door, browser]]) {
      this.sockets.add(socket);
      socket.on("error", () => {}).on("close", () => (this.sockets.delete(socket), other.destroy()));
    }
    door.pipe(browser);

    let head = Buffer.alloc(0);
    let body = 0; // bytes of this request that are still to come
    let stuckAt = -1; // of which so many are left when it gets stuck
    let part = 0;
    browser.on("data", (data) => {
      while (data.length) {
        if (body === 0) {
          head = Buffer.concat([head, data]);
          const end = head.indexOf("\r\n\r\n");
          if (end < 0) return;
          const text = head.toString("latin1", 0, end);
          door.write(head.subarray(0, end + 4));
          data = head.subarray(end + 4);
          head = Buffer.alloc(0);
          body = Number(/^content-length: *(\d+)/im.exec(text)?.[1] ?? 0);
          part = Number(/^PUT \S*[?&]partNumber=(\d+)/.exec(text)?.[1] ?? 0);
          stuckAt = part > this.lastWhole ? Math.ceil(body / 2) : -1;
          continue;
        }
        const passes = Math.min(data.length, stuckAt < 0 ? body : body - stuckAt);
        if (passes === 0) return; // stuck: whatever comes now goes nowhere
        if (!door.write(data.subarray(0, passes))) {
          browser.pause();
          door.once("drain", () => browser.resume());
        }
        body -= passes;
        data = data.subarray(passes);
        if (body === stuckAt) this.halfWay.add(part);
      }
    });
  }

  cut() {
    this.isCut = true;
    for (const socket of this.sockets) socket.destroy();
    this.server.close();
  }
}
