/** What a phone does with the answer to a request that saves (contracts/recording.md, "Answers"). Status 0: none came. `code`: all of Fellmark's refusals have one. */
export type Then = "go-on" | "again" | "send-from-missing" | "stop";

export function thenFor(status: number, code: string | null): Then {
  if (status >= 200 && status < 300) return "go-on";
  if (status === 409 && code === "points-missing") return "send-from-missing";
  if (status === 401 || status === 408 || status === 429) return "again";
  return status >= 400 && status < 500 && code !== null ? "stop" : "again";
}
