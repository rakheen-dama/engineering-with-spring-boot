export type Screen = "ride" | "trips" | "drive" | "dispatch" | "nowhere";
const SCREENS: Record<string, Screen> = { "": "ride", trips: "trips", drive: "drive", dispatch: "dispatch" };
export const screenOf = (path: string): Screen => SCREENS[path.replace(/^\/+|\/+$/g, "")] ?? "nowhere";
