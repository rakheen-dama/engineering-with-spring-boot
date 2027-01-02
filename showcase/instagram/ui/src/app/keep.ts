// What this browser keeps, if it lets us: with storage blocked or full every use of it throws.

const attempt = <T,>(use: () => T): T | null => {
  try {
    return use();
  } catch {
    return null;
  }
};

const PERSON = "halfstop-person";

/** Who was chosen in this tab; in a new one, who was chosen last in this browser. So two tabs can be two people. */
export const keptPerson = () => attempt(() => sessionStorage.getItem(PERSON)) ?? attempt(() => localStorage.getItem(PERSON));
export function keepPerson(id: string) {
  attempt(() => sessionStorage.setItem(PERSON, id));
  attempt(() => localStorage.setItem(PERSON, id));
}

/** The last answer, for a page that opens while its service is away. */
export const kept = <T,>(name: string): T | null => attempt(() => JSON.parse(localStorage.getItem(`halfstop.${name}`) ?? "null") as T | null);
export const keep = (name: string, value: unknown) => void attempt(() => localStorage.setItem(`halfstop.${name}`, JSON.stringify(value)));
/** Uploads that were sent from this browser, until they are over. */
export const keepSending = (draft: string) => keep(`sending.${draft}`, true);
export const keptSending = (draft: string) => kept<boolean>(`sending.${draft}`) === true;
/** Another tab of this browser has begun one. Returns "don't tell any more". */
export function onSending(tell: () => void): () => void {
  const heard = (e: StorageEvent) => void (e.key?.startsWith("halfstop.sending.") && e.newValue && tell());
  window.addEventListener("storage", heard);
  return () => window.removeEventListener("storage", heard);
}
export const forgetSending = (draft: string) => void attempt(() => localStorage.removeItem(`halfstop.sending.${draft}`));
export const keepTheme = (theme: string) => void attempt(() => localStorage.setItem("theme", theme));
