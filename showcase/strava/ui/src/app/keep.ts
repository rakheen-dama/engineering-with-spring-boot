// What this browser keeps, if it lets us: with storage blocked or full every use of it throws.

const attempt = <T,>(use: () => T): T | null => {
  try {
    return use();
  } catch {
    return null;
  }
};

const PERSON = "fellmark-person";

/** Who was chosen in this tab; in a new one, who was chosen last on this phone. So two tabs can be two people. */
export const keptPerson = () => attempt(() => sessionStorage.getItem(PERSON)) ?? attempt(() => localStorage.getItem(PERSON));
export function keepPerson(id: string) {
  attempt(() => sessionStorage.setItem(PERSON, id));
  attempt(() => localStorage.setItem(PERSON, id));
}

/** The last answer, for a page that opens without a network. */
export const kept = <T,>(name: string): T | null => attempt(() => JSON.parse(localStorage.getItem(`fellmark-${name}`) ?? "null") as T | null);
export const keep = (name: string, value: unknown) => void attempt(() => localStorage.setItem(`fellmark-${name}`, JSON.stringify(value)));
