import type { Entry, Refusal, Stored } from "./types.ts";

/** What was to be added to isn't in the journal any more: the site's data was cleared. */
export class Gone extends Error {}

/**
 * Where a recording is until the server has it. Every write is one transaction, and counts only once it is on the disk.
 * `append`, `finish` and `refuse` fail with Gone, and write nothing, if the recording isn't there.
 */
export interface Journal {
  recordings(): Promise<Stored[]>;
  /** In the order they were written. */
  entries(activityId: string): Promise<Entry[]>;
  start(recording: Stored, entry: Entry): Promise<void>;
  append(entry: Entry): Promise<void>;
  /** The last entry, and "finished", or neither. */
  finish(entry: Entry): Promise<void>;
  /** It stays here, and is never sent again. */
  refuse(activityId: string, refusal: Refusal): Promise<void>;
  /** Only when the server has it. */
  forget(activityId: string): Promise<void>;
}

const RECORDINGS = "recordings";
const ENTRIES = "entries";

/** IndexedDB `fellmark`, version 1 (contracts/recording.md, "The page's journal"). */
export class BrowserJournal implements Journal {
  private db: Promise<IDBDatabase> | null = null;
  /** Given up by us, because the recording isn't there. A browser that drops the connection ends one without a reason, too. */
  private readonly gone = new WeakSet<IDBTransaction>();

  private open(): Promise<IDBDatabase> {
    this.db ??= new Promise<IDBDatabase>((resolve, reject) => {
      const request = indexedDB.open("fellmark", 1);
      request.onupgradeneeded = () => {
        request.result.createObjectStore(RECORDINGS, { keyPath: "activityId" });
        request.result.createObjectStore(ENTRIES, { autoIncrement: true }).createIndex("activityId", "activityId");
      };
      request.onerror = () => reject(request.error);
      request.onsuccess = () => {
        // The browser may drop the connection (its storage process died): the next use opens another.
        request.result.onclose = () => (this.db = null);
        resolve(request.result);
      };
    }).catch((e) => {
      this.db = null;
      throw e;
    });
    return this.db;
  }

  /** Settles when the transaction has: for a strict one, when it is on the disk. */
  private async run<T>(mode: IDBTransactionMode, work: (tx: IDBTransaction) => IDBRequest<T> | void): Promise<T> {
    const db = await this.open();
    return new Promise<T>((resolve, reject) => {
      let tx: IDBTransaction;
      try {
        tx = db.transaction([RECORDINGS, ENTRIES], mode, { durability: "strict" });
      } catch (e) {
        this.db = null; // closed under us
        return reject(e);
      }
      const request = work(tx);
      tx.oncomplete = () => resolve(request?.result as T);
      tx.onabort = () => reject(this.gone.has(tx) ? new Gone() : (tx.error ?? new Error("The journal's transaction was given up.")));
    });
  }

  recordings = () => this.run<Stored[]>("readonly", (tx) => tx.objectStore(RECORDINGS).getAll());
  entries = (activityId: string) => this.run<Entry[]>("readonly", (tx) => tx.objectStore(ENTRIES).index("activityId").getAll(activityId));

  start = (recording: Stored, entry: Entry) => this.run<void>("readwrite", (tx) => {
    tx.objectStore(RECORDINGS).add(recording);
    tx.objectStore(ENTRIES).add(entry);
  });

  append = (entry: Entry) => this.run<void>("readwrite", (tx) => {
    tx.objectStore(ENTRIES).add(entry);
    this.change(tx, entry.activityId, {});
  });

  finish = (entry: Entry) => this.run<void>("readwrite", (tx) => {
    tx.objectStore(ENTRIES).add(entry);
    this.change(tx, entry.activityId, { status: "finished" });
  });

  refuse = (activityId: string, refusal: Refusal) => this.run<void>("readwrite", (tx) => this.change(tx, activityId, { status: "refused", refusal }));

  forget = (activityId: string) => this.run<void>("readwrite", (tx) => {
    tx.objectStore(RECORDINGS).delete(activityId);
    const cursor = tx.objectStore(ENTRIES).index("activityId").openKeyCursor(activityId);
    cursor.onsuccess = () => {
      if (!cursor.result) return;
      tx.objectStore(ENTRIES).delete(cursor.result.primaryKey);
      cursor.result.continue();
    };
  });

  private change(tx: IDBTransaction, activityId: string, change: Partial<Stored>) {
    const store = tx.objectStore(RECORDINGS);
    const read = store.get(activityId);
    read.onsuccess = () => {
      if (!read.result) {
        this.gone.add(tx);
        tx.abort();
      } else if (Object.keys(change).length) store.put({ ...read.result, ...change });
    };
  }
}
