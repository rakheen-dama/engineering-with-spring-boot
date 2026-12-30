import { expect, type BrowserContext, type Page } from "@playwright/test";
import { Dispatcher, Person, type RideStatus } from "./api.ts";
import { away, destinationOf, metresBetween, type Area, type Place } from "./geo.ts";
import { offersSince } from "./infra.ts";
import { Kerbline, PEOPLE, type Who } from "./screen.ts";
import { by, left, within } from "./wait.ts";

// People in front of their screens: each has a browser context of their own.

export class Somebody {
  readonly context: BrowserContext;
  readonly who: Who;
  readonly person: Person;
  readonly area: Area;
  page: Page;
  app: Kerbline;

  constructor(context: BrowserContext, page: Page, who: Who, area: Area) {
    [this.context, this.page, this.who, this.area] = [context, page, who, area];
    this.person = new Person(who);
    this.app = new Kerbline(page);
  }

  async newTab(address: string): Promise<Kerbline> {
    const tab = new Kerbline(await this.context.newPage());
    await tab.open(address);
    return tab;
  }
  /** The page is closed, and the same browser opens it again. */
  async openAgain(address: string) {
    for (const page of this.context.pages()) await page.close();
    this.page = await this.context.newPage();
    this.app = new Kerbline(this.page);
    await this.app.open(address);
  }
}

/** The address of the ride page with the map on this area. */
export const ridePage = ({ lat, lng }: Place) => `/?at=${lat},${lng}`;

export class Rider extends Somebody {
  /** Asks for the price of the area's trip on a page that has just been opened, and returns it. */
  async getPrice(pickup: Place = this.area): Promise<number> {
    await this.app.open(ridePage(this.area));
    await this.app.askForPrice(pickup, destinationOf(pickup));
    return this.app.price();
  }
  /**
   * Presses "request" at that price. `at` is the moment of the press; the ride's id follows once the screen has it. A limit that runs from the
   * press is watched from the press, not from the answer: hand `id` on as it is.
   */
  pressRequest(): { id: Promise<string>; at: number } {
    const at = Date.now();
    const id = this.app.by("request").click().then(() => this.app.rideOnScreen());
    id.catch(() => {}); // whoever waits for it hears of it
    return { id, at };
  }
  async request(): Promise<{ id: string; at: number }> {
    const { id, at } = this.pressRequest();
    return { id: await id, at };
  }
  async rides() {
    await this.getPrice();
    return this.request();
  }
  /** `at` is the moment of the press, for a limit that runs from it. */
  pressCancel(): { done: Promise<void>; at: number } {
    const at = Date.now();
    const done = this.app.by("cancel").click();
    done.catch(() => {});
    return { done, at };
  }
  cancel = () => this.pressCancel().done;
  /** The screen shows this ride in this state. */
  async sees(ride: string, status: RideStatus, deadline: number, why = `${PEOPLE[this.who]} sees ${status}`) {
    await expect(this.app.ride(ride, status), why).toBeVisible({ timeout: left(deadline, why) });
  }
  /** "Matched": the screen shows it, with the driver. */
  async isMatched(ride: string, deadline: number, why = `${PEOPLE[this.who]} is matched`): Promise<string> {
    await Promise.all([this.sees(ride, "MATCHED", deadline, why), expect(this.app.seen("driver-name"), why).toHaveText(/\S/, { timeout: left(deadline, why) })]);
    return (await this.app.by("driver-name").innerText()).trim();
  }
}

export class Driver extends Somebody {
  /** When a position was taken, and what was said to every one. */
  readonly pings: { at: number; status: number }[] = [];
  place!: Place;

  listen() {
    this.context.on("response", (r) => {
      if (r.request().method() === "POST" && new URL(r.url()).pathname === "/api/driver/position") this.pings.push({ at: Date.now(), status: r.status() });
    });
    return this;
  }

  /** On duty so many metres from the pickup: the page has sent a position and it was taken (ACCEPTANCE.md). */
  async onDuty(metres: number, bearing = 0) {
    this.place = away(this.area, metres, bearing);
    expect(Math.abs(metresBetween(this.place, this.area) - metres), "setup: the place is where it should be").toBeLessThan(1);
    await this.app.open(`/drive?at=${this.area.lat},${this.area.lng}`);
    await this.app.standAt(this.place);
    const at = Date.now();
    await this.app.by("on-duty").click();
    await within(20, `${PEOPLE[this.who]} is on duty: a position was taken`, () => this.pings.some((p) => p.at >= at && p.status === 204), 100);
    await expect(this.app.by("duty")).toHaveAttribute("data-state", "on");
  }

  /** The screen shows an offer for this ride, by then. Returns the offer. While the ride's id isn't known yet, any card is waited for, and must be this ride's. */
  async sees(ride: string | Promise<string>, deadline: number, why = `${PEOPLE[this.who]} sees the offer`): Promise<string> {
    const card = this.app.offer(typeof ride === "string" ? { ride } : {});
    await expect(card, why).toBeVisible({ timeout: left(deadline, why) });
    const [offer, of] = [await card.getAttribute("data-offer"), await card.getAttribute("data-ride")];
    expect(of, `${why}: for this ride`).toBe(await ride);
    return offer!;
  }
  /** "Asked": the screen shows it, and `offers` has it, both by then. */
  async isAsked(ride: string | Promise<string>, deadline: number, why = `${PEOPLE[this.who]} is asked`): Promise<string> {
    const [offer, row] = await Promise.all([
      this.sees(ride, deadline, why),
      by(deadline, `${why}: offers has it too`, async () => {
        const id = await ride;
        return (await offersSince(0)).findLast((o) => o.ride === id && o.driver === this.who);
      }),
    ]);
    expect(offer, `${why}: the screen and offers have the same one`).toBe(row.id);
    return offer;
  }
  /** Answers as soon as the screen shows the offer: well within the second that ACCEPTANCE.md gives them. */
  async answers(ride: string, answer: "accept" | "decline", deadline: number): Promise<string> {
    const offer = await this.sees(ride, deadline);
    const at = Date.now();
    await this.app.by(answer).click({ timeout: 2000 });
    if (Date.now() - at > 1000) throw new Error(`setup: ${this.who} took ${Date.now() - at} ms to press ${answer}, and answers within 1 s`);
    return offer;
  }
  /** An offer's end on this machine's clock, from how long the server says is left. */
  async endOfOffer(offer: string): Promise<number> {
    const now = await this.person.now();
    if (now.offer?.offerId !== offer) throw new Error(`setup: ${this.who} has another offer, or none: ${JSON.stringify(now.offer)}`);
    return Date.now() + Date.parse(now.offer.expiresAt) - Date.parse(now.serverTime);
  }
}

export class DispatcherAtWork extends Somebody {
  readonly gwen = new Dispatcher();

  /** With the city's switch on the page; true once the city says so. Returns the moment of the press. */
  async partner(which: "maps" | "push", answering: boolean): Promise<number> {
    const at = Date.now();
    await this.app.switchPartner(which, answering);
    await within(10, `the ${which} ${answering ? "answer" : "refuse"}`, async () => (await this.gwen.city()).partners[which] === answering, 100);
    return at;
  }
}
