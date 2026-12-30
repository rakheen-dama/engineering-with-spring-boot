import type { Place } from "../logic/geo";

// What this browser keeps, if it lets us: with storage blocked or full every use of it throws.

const attempt = <T,>(use: () => T): T | null => {
  try {
    return use();
  } catch {
    return null;
  }
};

const PERSON = "kerbline-person";

/** Who was chosen in this tab; in a new one, who was chosen last in this browser. So two tabs can be two people. */
export const keptPerson = () => attempt(() => sessionStorage.getItem(PERSON)) ?? attempt(() => localStorage.getItem(PERSON));
export function keepPerson(id: string) {
  attempt(() => sessionStorage.setItem(PERSON, id));
  attempt(() => localStorage.setItem(PERSON, id));
}

/** The last answer, for a page that opens while its service is away. */
export const kept = <T,>(name: string): T | null => attempt(() => JSON.parse(localStorage.getItem(`kerbline.${name}`) ?? "null") as T | null);
export const keep = (name: string, value: unknown) => void attempt(() => localStorage.setItem(`kerbline.${name}`, JSON.stringify(value)));

/** That a driver is on duty, and where (contracts/phone.md). */
export const keptDuty = (driver: string): Place | null => {
  const place = kept<Place>(`duty.${driver}`);
  return place && Number.isFinite(place.lat) && Number.isFinite(place.lng) ? { lat: place.lat, lng: place.lng } : null;
};
export const keepDuty = (driver: string, place: Place) => keep(`duty.${driver}`, place);
export const forgetDuty = (driver: string) => void attempt(() => localStorage.removeItem(`kerbline.duty.${driver}`));
