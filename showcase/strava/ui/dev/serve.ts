// The mock by hand: npm run dev:mock: the dev server on 31290 with the mock behind it (31291, which also serves the built page).
import { spawn } from "node:child_process";
import { furnish, Mock, out } from "./mock.ts";

const mock = await new Mock().start(31291);
furnish(mock);
out(mock, "emil");
console.log(`the built page: ${mock.origin}   the dev server: http://localhost:31290`);
spawn("npx", ["vite", "--port", "31290"], { stdio: "inherit", env: { ...process.env, API_TARGET: mock.origin } }).on("exit", () => process.exit());
