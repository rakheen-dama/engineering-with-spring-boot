// `npm run dev:mock`: Vite's dev server with the canned answers behind it. Ctrl-C stops both.
import { spawn } from "node:child_process";
import path from "node:path";

const here = import.meta.dirname;
const mock = spawn(process.execPath, [path.join(here, "mock-server.ts"), "31191"], { stdio: "inherit" });
const vite = spawn(process.execPath, [path.join(here, "../node_modules/vite/bin/vite.js")], { cwd: path.dirname(here), stdio: "inherit", env: { ...process.env, API_TARGET: "http://127.0.0.1:31191" } });
const stop = () => {
  mock.kill();
  vite.kill();
};
mock.on("exit", stop);
vite.on("exit", stop);
process.on("SIGINT", stop);
process.on("SIGTERM", stop);
