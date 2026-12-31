import { readFileSync } from "node:fs";

// Places and distances, by the contract's own earth (contracts/phone.md), and the areas of contracts/vectors/regions.json.

export interface Place {
  lat: number;
  lng: number;
}
export interface Area extends Place {
  name: string;
  region: string;
  shard: number;
  asked3km: { region: string; shard: number }[];
  asked10km: { region: string; shard: number }[];
}

const RADIUS = 6_372_797.560856;
const radians = (degrees: number) => (degrees * Math.PI) / 180;
const six = (degrees: number) => Math.round(degrees * 1e6) / 1e6;

export function metresBetween(a: Place, b: Place): number {
  const [north, east] = [radians(b.lat - a.lat), radians(b.lng - a.lng)];
  const h = Math.sin(north / 2) ** 2 + Math.cos(radians(a.lat)) * Math.cos(radians(b.lat)) * Math.sin(east / 2) ** 2;
  return 2 * RADIUS * Math.asin(Math.min(1, Math.sqrt(h)));
}

/** The place so many metres away, in a straight line. Bearing 0 is north, 90 east. Good to a metre over the 8 km of a trip. */
export function away(from: Place, metres: number, bearing = 0): Place {
  const degree = (RADIUS * Math.PI) / 180;
  return {
    lat: six(from.lat + (Math.cos(radians(bearing)) * metres) / degree),
    lng: six(from.lng + (Math.sin(radians(bearing)) * metres) / (degree * Math.cos(radians(from.lat)))),
  };
}

/** As it is typed into the page. */
export const typed = ({ lat, lng }: Place) => `${lat}, ${lng}`;

const places: Area[] = JSON.parse(readFileSync(new URL("../../contracts/vectors/regions.json", import.meta.url), "utf8")).places;
export type AreaName = "J1" | "J2" | "J3" | "J4" | "J5" | "J6" | "J7" | "J8";
export function area(name: AreaName): Area {
  const found = places.find((p) => p.name === name);
  if (!found) throw new Error(`setup: contracts/vectors/regions.json has no ${name}`);
  return found;
}
/** Where the trips of an area go: 5 km away (ACCEPTANCE.md: 3 to 8 km). */
export const destinationOf = (pickup: Place) => away(pickup, 5000, 45);
