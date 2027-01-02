// The mock by hand:
//   npm run dev:mock     the dev server on 32390 with the mock behind it (API 32391, upload door 32392, edge 32393)
import { spawn } from "node:child_process";
import { ensureMedia } from "./media.ts";
import { furnish, Mock } from "./mock.ts";

await ensureMedia();
const mock = await new Mock().start([32391, 32392, 32393]);
furnish(mock);
console.log(`the built page: ${mock.origins.app}   the dev server: http://localhost:32390`);
spawn("npx", ["vite", "--port", "32390"], { stdio: "inherit", env: { ...process.env, API_TARGET: mock.origins.app } }).on("exit", () => process.exit());
