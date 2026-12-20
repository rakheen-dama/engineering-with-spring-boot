import { ATHLETE_ID } from "./names.ts";

// Addresses are paths; the gateway answers any of them with this page.

export type Route =
  | { screen: "record" | "feed" | "boards" | "friends" | "nowhere" }
  | { screen: "follow"; athleteId: string }
  | { screen: "activity"; athleteId: string; activityId: string };

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;

export function routeOf(path: string): Route {
  const [first, athleteId, activityId, more] = path.replace(/^\/+|\/+$/g, "").split("/");
  if (!first) return { screen: "record" };
  if (athleteId === undefined && (first === "feed" || first === "boards" || first === "friends")) return { screen: first };
  if (first === "follow" && ATHLETE_ID.test(athleteId ?? "") && activityId === undefined) return { screen: "follow", athleteId };
  if (first === "activities" && ATHLETE_ID.test(athleteId ?? "") && UUID.test(activityId ?? "") && more === undefined) return { screen: "activity", athleteId, activityId };
  return { screen: "nowhere" };
}

export const followPath = (athleteId: string) => `/follow/${athleteId}`;
export const activityPath = (athleteId: string, activityId: string) => `/activities/${athleteId}/${activityId}`;
