import type { Problem } from "../app/types.ts";

export class ApiError extends Error {
  /** 0: nobody answered. */
  readonly status: number;
  readonly title: string;
  readonly detail: string;
  readonly traceId: string | null;
  readonly problem: Problem;

  constructor(status: number, title: string, detail: string, traceId: string | null, problem: Problem = {}) {
    super(detail || title);
    this.status = status;
    this.title = title;
    this.detail = detail;
    this.traceId = traceId;
    this.problem = problem;
  }

  get code(): string | undefined {
    return this.problem.code;
  }

  /** Somebody else is here now, or the page has moved on: nobody waits for this answer. */
  get dropped(): boolean {
    return this.problem.code === "dropped";
  }

  /** No answer, or an outage: the same question may work later. */
  get maybeLater(): boolean {
    return !this.dropped && (this.status === 0 || this.status >= 500);
  }
}
