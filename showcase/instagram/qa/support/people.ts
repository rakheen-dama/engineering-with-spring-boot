import type { BrowserContext, Page } from "@playwright/test";
import { Person } from "./api.ts";
import type { TestFile } from "./files.ts";
import { Halfstop, PEOPLE, type Who } from "./screen.ts";
import type { Traffic } from "./traffic.ts";
import type { History } from "./watching.ts";

// Somebody in front of their screen: a browser context of their own.

export class Somebody {
  readonly who: Who;
  readonly name: string;
  readonly person: Person;
  readonly context: BrowserContext;
  readonly page: Page;
  readonly app: Halfstop;
  readonly traffic: Traffic;
  /** What their feed showed, at every moment. */
  readonly history: History;
  private readonly closing: () => Promise<void>;
  private readonly remember: (person: Person, draft: string) => void;
  isOpen = true;

  constructor(who: Who, context: BrowserContext, page: Page, traffic: Traffic, history: History, remember: (person: Person, draft: string) => void, closing: () => Promise<void>) {
    [this.who, this.name, this.context, this.page, this.traffic, this.history, this.remember, this.closing] = [who, PEOPLE[who], context, page, traffic, history, remember, closing];
    this.person = new Person(who);
    this.app = new Halfstop(page);
  }

  async posts(file: TestFile, caption: string) {
    const sent = await this.app.newPost(file, caption);
    this.remember(this.person, sent.draft);
    return sent;
  }
  async close() {
    if (!this.isOpen) return;
    this.isOpen = false;
    await this.closing();
  }
}
