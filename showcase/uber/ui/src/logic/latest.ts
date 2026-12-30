/**
 * Answers overtake each other. One counts if it was asked for after the last one that counted had come, or if the server
 * gave it later. The first half is for two copies of a service whose clocks differ a little.
 */
export class LatestWord {
  private said = -Infinity;
  private counted = 0;

  /** Before asking: a ticket for the answer. */
  asking = () => this.counted;

  counts(ticket: number, serverTime: string): boolean {
    const said = Date.parse(serverTime);
    if (ticket !== this.counted && said < this.said) return false;
    this.said = said;
    this.counted++;
    return true;
  }
}
