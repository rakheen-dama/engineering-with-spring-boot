// The mock by hand: npm run dev:mock: Vite on 32190 with the mock behind it (32191, which also serves the built page).
import { spawn } from "node:child_process";
import { Mock } from "./mock.ts";

const mock = (await new Mock().start(32191)).afternoon();
mock.desks.lending.loansPerSecond = 60;
console.log(`the built page: ${mock.origin}   the dev server: http://127.0.0.1:32190`);
spawn("npx", ["vite", "--port", "32190", "--host", "127.0.0.1"], { stdio: "inherit", env: { ...process.env, API_TARGET: mock.origin } }).on("exit", () => process.exit());
