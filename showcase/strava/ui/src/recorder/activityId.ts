/** A UUIDv7: its first 48 bits are the start in milliseconds (contracts/recording.md). */
export function activityIdAt(startMs: number, random: Uint8Array = crypto.getRandomValues(new Uint8Array(10))): string {
  const hex = startMs.toString(16).padStart(12, "0") + Array.from(random, (b) => b.toString(16).padStart(2, "0")).join("");
  const variant = ((parseInt(hex[16], 16) & 3) | 8).toString(16);
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-7${hex.slice(13, 16)}-${variant}${hex.slice(17, 20)}-${hex.slice(20, 32)}`;
}

export const ACTIVITY_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
export const startOf = (activityId: string) => parseInt(activityId.slice(0, 8) + activityId.slice(9, 13), 16);
