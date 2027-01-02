import type { Picture } from "../app/types.ts";

/** `srcset`: every width there is; the browser picks. */
export const srcSet = (pictures: Picture[], kind: "webpUrl" | "jpegUrl") => pictures.map((p) => `${p[kind]} ${p.width}w`).join(", ");

/** contracts/media.md: the column is 680 CSS pixels from 720 on. */
export const IN_THE_FEED = "(min-width: 720px) 680px, 100vw";
export const IN_THE_GRID = "(min-width: 720px) 226px, 33vw";

/** Width over height of the room it gets before it is there. A strip or a tower is shown whole, with bare ground beside it. */
export const frame = ({ width, height }: { width: number; height: number }) => Math.min(3, Math.max(2 / 3, width / height));
