/** Server-sent events out of a stream's pieces, wherever they were cut. Comments are no events. */
export class EventReader {
  private rest = "";
  private type = "";
  private data: string[] = [];

  read(piece: string): { type: string; data: string }[] {
    const lines = (this.rest + piece).split("\n");
    this.rest = lines.pop()!;
    const events: { type: string; data: string }[] = [];
    for (const raw of lines) {
      const line = raw.endsWith("\r") ? raw.slice(0, -1) : raw;
      if (line === "") {
        if (this.data.length) events.push({ type: this.type || "message", data: this.data.join("\n") });
        this.type = "";
        this.data = [];
      } else if (!line.startsWith(":")) {
        const [field, ...value] = line.split(":");
        const text = value.join(":").replace(/^ /, "");
        if (field === "event") this.type = text;
        if (field === "data") this.data.push(text);
      }
    }
    return events;
  }
}
