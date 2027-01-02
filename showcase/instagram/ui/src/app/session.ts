import { Client } from "./api";
import type { FeedPage, Newest, Person, PostsPage } from "./types";
import { Uploads } from "./uploading";
import { Circle } from "../logic/circle";
import { Composing } from "../logic/composing";
import { DraftBook } from "../logic/draftBook";
import { Feed } from "../logic/feed";
import { PostsOf } from "../logic/postsOf";

/** The reader counts as being at the top: a page that is loaded again moves nothing they are looking at. */
export const atTop = () => window.scrollY < 24;

/** Everything that belongs to whoever is acting. When somebody else is chosen there is a new one, so nothing of one person reaches the next. */
export class Session {
  readonly client: Client;
  readonly circle = new Circle();
  readonly drafts = new DraftBook();
  readonly uploads: Uploads;
  readonly composing: Composing;
  readonly feed: Feed;
  private readonly profiles = new Map<string, PostsOf>();

  constructor(person: string | null) {
    const client = (this.client = new Client(person));
    this.uploads = new Uploads(client, this.drafts);
    this.composing = new Composing((file, caption) => this.uploads.start(file, caption));
    this.feed = new Feed({
      page: (cursor, background) => client.get<FeedPage>(`/api/feed?limit=20${cursor ? `&cursor=${cursor}` : ""}`, background),
      newest: () => client.get<Newest>("/api/feed/newest", true),
      hides: this.circle.hides,
      atTop,
      followedAgain: () => this.circle.followedAgain((id) => client.get<Person>(`/api/people/${id}`, true)),
    });
    this.circle.subscribe(this.feed.hidingChanged);
  }

  /** `kept`: as it was when it was left. */
  postsOf(person: string, kept: boolean): PostsOf {
    let posts = kept ? this.profiles.get(person) : undefined;
    if (!posts) this.profiles.set(person, (posts = new PostsOf((cursor, again) => this.client.get<PostsPage>(`/api/people/${person}/posts?limit=30${cursor ? `&cursor=${cursor}` : ""}`, again))));
    return posts;
  }

  /** Something of theirs would stop if somebody else were here. */
  get sending() {
    return this.uploads.busy || this.composing.state.busy;
  }

  close() {
    this.uploads.close();
    this.client.close();
  }
}
