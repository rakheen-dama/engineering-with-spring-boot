// The mock by hand: npm run dev:mock: the dev server on 32190 with the mock behind it (32191, which also serves the built page).
import { spawn } from "node:child_process";
import { Mock, off } from "./mock.ts";

const mock = await new Mock().start(32191);
mock.past("ada", "dee", 90, "COMPLETED", off(0, 0), off(3000, 2500));
console.log(`the built page: ${mock.origin}   the dev server: http://localhost:32190`);
spawn("npx", ["vite", "--port", "32190"], { stdio: "inherit", env: { ...process.env, API_TARGET: mock.origin } }).on("exit", () => process.exit());
