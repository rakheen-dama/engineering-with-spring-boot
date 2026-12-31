// Where Dueslip is. Everything that differs between environments comes from the environment.
export const BASE_URL = process.env.BASE_URL ?? "http://127.0.0.1:31100";
/** The compose project: its containers are <PROJECT>-<service>-1. */
export const PROJECT = process.env.QA_PROJECT ?? "showcase-top-k";
