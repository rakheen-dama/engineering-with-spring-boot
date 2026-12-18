// The mock by hand:
//   npm run dev:mock     the dev server on 31290 with the mock behind it (API 31291, upload door 31292, edge 31293)
import { spawn } from "node:child_process";
import { ensureMedia } from "./media.ts";
import { furnish, Mock } from "./mock.ts";

await ensureMedia();
const mock = await new Mock().start([31291, 31292, 31293]);
furnish(mock);
console.log(`the built page: ${mock.origins.app}   the dev server: http://localhost:31290`);
spawn("npx", ["vite", "--port", "31290"], { stdio: "inherit", env: { ...process.env, API_TARGET: mock.origins.app } }).on("exit", () => process.exit());
