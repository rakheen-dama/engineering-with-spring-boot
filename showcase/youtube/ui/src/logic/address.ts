// The signed address a clip is watched from runs out. hls.js keeps the addresses it has read, so each request gets the
// newest token just before it is sent, and a refusal (403, 410) of the newest one fetches another.

const SIGNED = /\/v\/[^/]+\/\d+\//;

export class WatchAddress {
  private token: string;
  private version = 1;
  private renewing: Promise<void> | null = null;
  /** With which token a file was last asked for. */
  private readonly asked = new Map<string, number>();
  private readonly fetchNew: () => Promise<string>;

  constructor(playlistUrl: string, fetchNew: () => Promise<string>) {
    this.token = tokenOf(playlistUrl);
    this.fetchNew = fetchNew;
  }

  /** The same file, with the newest token; waits while one is being fetched. */
  async current(url: string): Promise<string> {
    await this.renewing;
    this.asked.set(fileOf(url), this.version);
    return url.replace(SIGNED, this.token);
  }

  /** The edge refused this file's token. One that has been replaced meanwhile isn't asked for twice. */
  refused(url: string) {
    if (this.renewing || (this.asked.get(fileOf(url)) ?? this.version) < this.version) return;
    this.renewing = this.fetchNew()
      .then((fresh) => {
        this.token = tokenOf(fresh);
        this.version++;
      })
      .catch(() => {}) // the next try is refused as well, and asks again
      .finally(() => (this.renewing = null));
  }
}

const tokenOf = (url: string) => SIGNED.exec(url)![0];
const fileOf = (url: string) => url.replace(SIGNED, "/");
