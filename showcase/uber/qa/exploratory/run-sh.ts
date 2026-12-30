import { fileURLToPath } from "node:url";

/** The app's run.sh; checks/ puts the fake's in its place. */
export const RUN_SH = process.env.QA_RUN_SH ?? fileURLToPath(new URL("../../run.sh", import.meta.url));
