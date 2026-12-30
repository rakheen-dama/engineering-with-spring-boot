import { expect, type Locator, type Page } from "@playwright/test";
import type { RideStatus } from "./api.ts";
import { BASE_URL } from "./env.ts";
import { typed, type Place } from "./geo.ts";
import { left, within } from "./wait.ts";

// Kerbline's pages. Everything the journeys assume about the UI is in this file: the test ids and addresses of contracts/README.md, "Names QA
// relies on", and where those leave something open, an assumption marked ASSUMED.

export const PEOPLE = { ada: "Ada", ben: "Ben", cas: "Cas", dee: "Dee", eli: "Eli", finn: "Finn", gwen: "Gwen" } as const;
export type Who = keyof typeof PEOPLE;
export const CARS = { dee: ["Dee", "Blue Toyota Corolla", "KRB 104"], eli: ["Eli", "White VW Polo", "KRB 217"], finn: ["Finn", "Red Kia Rio", "KRB 388"] } as const;

/** Straight or curly: the page may set either. */
const says = (text: string) => new RegExp(text.replace(/[.*+?^${}()|[\]\\]/g, "\\$&").replaceAll("'", "['’]"), "i");
export const TEXT = {
  noPrice: says("We can't price this right now"),
  carUnknown: says("We don't know where the car is right now"),
  tooLate: says("Too late"),
};

export class Kerbline {
  readonly page: Page;

  constructor(page: Page) {
    this.page = page;
  }

  by = (id: string): Locator => this.page.getByTestId(id);
  /** Only while it can be seen: a text in something hidden is no text. */
  seen = (id: string): Locator => this.by(id).filter({ visible: true });
  async open(address: string) {
    await this.page.goto(address, { waitUntil: "domcontentloaded" });
  }
  /** Within the page, as a person goes: a phone on duty stays on duty. ASSUMED: there is a link to each of these addresses. */
  async go(to: "/" | "/trips" | "/drive" | "/dispatch") {
    await this.page.locator(`a[href="${to}"]`).first().click();
    await expect(this.page).toHaveURL(new URL(to, BASE_URL).href);
  }

  /**
   * Who is using this browser. ASSUMED, as in the other showcases: somebody new is asked first, with a button `be-<person>` each; otherwise
   * `switcher` opens a list with `person-<person>`, or is a <select>. Then `switcher` shows the name, and it outlives a reload.
   */
  async actAs(who: Who) {
    const [welcome, switcher] = [this.by(`be-${who}`), this.by("switcher")];
    await within(15, "the page asks who this is, or says it", async () => (await welcome.isVisible()) || (await switcher.isVisible()), 100);
    if (await welcome.isVisible()) await welcome.click();
    else if (await switcher.evaluate((e) => e instanceof HTMLSelectElement)) await switcher.selectOption(who);
    else if (!(await switcher.innerText()).includes(PEOPLE[who])) {
      await switcher.click();
      await this.by(`person-${who}`).click();
    }
    await expect.poll(() => switcher.evaluate((e) => (e instanceof HTMLSelectElement ? e.selectedOptions[0]?.text : (e as HTMLElement).innerText) ?? ""), "the page acts as this person").toContain(PEOPLE[who]);
  }

  // ── Ride ──

  /** ASSUMED: a place that was typed counts once the field is left. */
  private async type(field: string, place: Place) {
    await this.by(field).fill(typed(place));
    await this.by(field).blur();
  }
  async askForPrice(pickup: Place, destination: Place) {
    await this.type("pickup", pickup);
    await this.type("destination", destination);
    await this.by("estimate").click();
  }
  /** The price on the screen, in cents. */
  async price(): Promise<number> {
    await expect(this.seen("price"), "a price is on the screen").toHaveAttribute("data-cents", /^\d+$/, { timeout: 15_000 });
    return Number(await this.by("price").getAttribute("data-cents"));
  }
  /** The ride on the screen: any, or this one, in this state. */
  ride = (id?: string, status?: RideStatus) => this.page.locator(`[data-testid="ride"]${id ? `[data-ride="${id}"]` : "[data-ride]"}${status ? `[data-status="${status}"]` : ""}`);
  async rideOnScreen(timeout = 10_000): Promise<string> {
    await expect(this.ride(), "a ride is on the screen").toBeVisible({ timeout });
    return (await this.ride().getAttribute("data-ride"))!;
  }
  async car(): Promise<Place | null> {
    const car = this.seen("car");
    if (!(await car.count())) return null;
    const [lat, lng] = [await car.getAttribute("data-lat"), await car.getAttribute("data-lng")];
    return lat && lng ? { lat: Number(lat), lng: Number(lng) } : null;
  }

  // ── Trips ──

  trip = (ride: string) => this.by(`trip-${ride}`);

  // ── Drive ──

  async standAt(place: Place) {
    await this.type("my-place", place);
  }
  /** The card of an offer: any, one for this ride, or this very offer. */
  offer = ({ ride, offer }: { ride?: string; offer?: string } = {}) => this.page.locator(`[data-testid="offer"]${ride ? `[data-ride="${ride}"]` : ""}${offer ? `[data-offer="${offer}"]` : ""}`);

  // ── Dispatch ──

  /** ASSUMED: a checkbox, a switch, or a button with aria-pressed; on means that the partner answers. If it says neither, it is pressed. */
  async switchPartner(which: "maps" | "push", answering: boolean) {
    const toggle = this.by(`${which}-switch`);
    await expect(toggle).toBeEnabled({ timeout: 15_000 });
    const is = await toggle.evaluate((e) => (e instanceof HTMLInputElement ? String(e.checked) : (e.getAttribute("aria-checked") ?? e.getAttribute("aria-pressed"))));
    if (is !== String(answering)) await toggle.click();
  }

  /** Gone from the screen by then. */
  async gone(what: Locator, deadline: number, why: string) {
    await expect(what, why).toBeHidden({ timeout: left(deadline) });
  }
}
