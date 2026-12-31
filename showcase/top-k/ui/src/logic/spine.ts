export const CLOTHS = 12;

/** Which cloth a title is bound in: always the same one. Undyed (`null`) if the catalogue doesn't have it. */
export function cloth(titleId: string, title: string | null): number | null {
  if (title === null) return null;
  let hash = 2166136261;
  for (const c of titleId) hash = Math.imul(hash ^ c.charCodeAt(0), 16777619);
  return ((hash ^ (hash >>> 15)) >>> 0) % CLOTHS;
}

/** What the label on the spine says: the first letters of the first two words, without the article. */
export function initials(titleId: string, title: string | null): string {
  const words = (title ?? titleId).split(/[^\p{L}\p{N}]+/u).filter(Boolean);
  const [first = "?", second] = words.length > 1 && /^(the|a|an)$/i.test(words[0]) ? words.slice(1) : words;
  return (second ? [...first][0] + [...second][0] : [...first].slice(0, 2).join("")).toLocaleUpperCase("en");
}
