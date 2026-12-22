// Where Fellmark is. Everything that differs between environments comes from the environment.
export const BASE_URL = process.env.BASE_URL ?? "http://localhost:31100";
/** The compose project: its containers are <PROJECT>-<service>-1. */
export const PROJECT = process.env.QA_PROJECT ?? "showcase-strava";
if ((process.env.QA_ENV ?? "local") !== "local") throw new Error("QA knows compose only so far (QA_ENV=local)");
