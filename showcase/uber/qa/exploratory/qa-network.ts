import { connect, createServer, type Server, type Socket } from "node:net";

// Independent QA: a person's own network, between their browser and Kerbline. `cut`: every connection breaks and no new one is made. `stalled`:
// connections stay and nothing gets through, either way; when it goes on, what was sent arrives. `late`: answers come so many ms later.
export class Network {
  private state: "open" | "cut" | "stalled" = "open";
  late = 0;
  private readonly pairs = new Set<[Socket, Socket]>();
  private readonly server: Server;
  private waiting: (() => void)[] = [];
  address = "";

  constructor() {
    this.server = createServer((phone) => {
      if (this.state === "cut") return void phone.destroy();
      const kerbline = connect(31100, "127.0.0.1");
      const pair: [Socket, Socket] = [phone, kerbline];
      this.pairs.add(pair);
      const through = (from: Socket, to: Socket, ms: () => number) => {
        let last = Promise.resolve();
        from.on("data", (d) => {
          const wait = ms();
          const due = new Promise<void>((ok) => (wait ? setTimeout(ok, wait) : ok()));
          last = last.then(() => due).then(() => this.goesOn()).then(() => void (to.destroyed || to.write(d)));
        });
        from.on("end", () => (last = last.then(() => this.goesOn()).then(() => void to.end())));
      };
      through(phone, kerbline, () => 0);
      through(kerbline, phone, () => this.late);
      for (const s of pair) s.on("error", () => {}).on("close", () => { this.pairs.delete(pair); for (const o of pair) o.destroy(); });
    });
  }
  private goesOn = () => (this.state === "stalled" ? new Promise<void>((ok) => this.waiting.push(ok)) : Promise.resolve());

  async begin() {
    await new Promise<void>((ok) => this.server.listen(0, "127.0.0.1", ok));
    this.address = `http://localhost:${(this.server.address() as { port: number }).port}`;
    return this;
  }
  cut() {
    this.state = "cut";
    for (const pair of this.pairs) for (const s of pair) s.destroy();
  }
  stall() {
    this.state = "stalled";
  }
  open() {
    this.state = "open";
    for (const go of this.waiting.splice(0)) go();
  }
  end() {
    this.cut();
    this.server.close();
  }
}
