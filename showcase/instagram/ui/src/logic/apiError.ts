import type { Problem } from "../app/types.ts";

export class ApiError extends Error {
  /** 0: nobody answered. */
  readonly status: number;
  readonly problem: Problem;

  constructor(status: number, problem: Problem = {}) {
    super(problem.detail ?? problem.title ?? "No answer");
    this.status = status;
    this.problem = problem;
  }

  get code(): string | undefined {
    return this.problem.code;
  }

  /** Somebody else is here now: nobody waits for this answer. */
  get dropped(): boolean {
    return this.code === "dropped";
  }

  /** No answer, or an outage: the same request may work later. */
  get maybeLater(): boolean {
    return !this.dropped && (this.status === 0 || this.status >= 500);
  }
}

export const isCode = (error: unknown, ...codes: string[]) => error instanceof ApiError && codes.includes(error.code ?? "");
export const isAway = (error: unknown) => error instanceof ApiError && error.maybeLater;
export const isDropped = (error: unknown) => error instanceof ApiError && error.dropped;

/** What went wrong, in words. */
export function inWords(error: unknown): string {
  if (!(error instanceof ApiError)) return "Something went wrong on this page.";
  if (error.status === 0) return "Halfstop didn't answer.";
  return error.problem.detail || "Something went wrong on our side.";
}
