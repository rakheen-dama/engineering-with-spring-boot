/** Somebody else's name in a sentence, a title or a label: whichever way it is written, it turns nothing around it. */
export const isolated = (name: string) => `\u2068${name}\u2069`;

/** A name that can't be seen is no name: then the id. */
export const visibleName = ({ athleteId, name }: { athleteId: string; name?: string | null }) => (name && /[\p{L}\p{N}\p{P}\p{S}]/u.test(name) ? name : athleteId);

/** An athlete's id, as the contract has it. */
export const ATHLETE_ID = /^[a-z][a-z0-9-]{1,31}$/;

/** The colour somebody's route is painted in, and how their mark is made: always the same for the same id. */
export function markOf(athleteId: string): { colour: 0 | 1 | 2 | 3 | 4; form: 0 | 1 | 2 | 3 } {
  let h = 2166136261;
  for (const c of athleteId) h = Math.imul(h ^ c.codePointAt(0)!, 16777619) >>> 0;
  return { colour: ((h >>> 4) % 5) as 0, form: ((h >>> 1) % 4) as 0 };
}
