export type Screen = { name: "feed" | "new" | "drafts" | "people" | "nowhere" } | { name: "profile" | "post"; id: string };

/** contracts/README.md, "The page". */
export function screenOf(path: string): Screen {
  const [first, id, ...rest] = path.replace(/^\/+|\/+$/g, "").split("/");
  if (rest.length) return { name: "nowhere" };
  if (id === undefined) return first === "" ? { name: "feed" } : first === "new" || first === "drafts" || first === "people" ? { name: first } : { name: "nowhere" };
  if (first === "people" && /^[a-z][a-z0-9-]{1,31}$/.test(id)) return { name: "profile", id };
  if (first === "posts" && /^[0-9a-f-]{36}$/.test(id)) return { name: "post", id };
  return { name: "nowhere" };
}
