import { createHash } from "node:crypto";
import { readdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import path from "node:path";
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig, type Plugin } from "vite";

// Dev server on the app's +90 slot (31190); /api goes to the app on 31100 (run.sh up, or bootRun).
// `npm run build` writes dist/, which the app's Gradle build puts in its jar under static/.
const api = process.env.API_TARGET ?? "http://localhost:31100";

/** Writes dist/sw.js: src/worker/sw.js with the names of everything that was built, and a version made of all of it. */
function serviceWorker(): Plugin {
  return {
    name: "fellmark-service-worker",
    apply: "build",
    writeBundle({ dir }) {
      const files = (readdirSync(dir!, { recursive: true }) as string[]).filter((f) => statSync(path.join(dir!, f)).isFile() && f !== "sw.js").sort();
      const worker = readFileSync(path.resolve(import.meta.dirname, "src/worker/sw.js"), "utf8");
      const hash = createHash("sha256").update(worker);
      for (const f of files) hash.update(f).update(readFileSync(path.join(dir!, f)));
      const addresses = files.map((f) => (f === "index.html" ? "/" : `/${f.replaceAll(path.sep, "/")}`));
      writeFileSync(path.join(dir!, "sw.js"), worker.replace("__VERSION__", hash.digest("hex").slice(0, 12)).replace("__FILES__", JSON.stringify(addresses)));
    },
  };
}

export default defineConfig({
  plugins: [react(), tailwindcss(), serviceWorker()],
  resolve: {
    alias: { "@": path.resolve(import.meta.dirname, "./src") },
  },
  server: {
    port: 31190,
    strictPort: true,
    proxy: {
      "/api": api,
      "/swagger-ui": api,
    },
  },
  build: {
    outDir: "dist",
    emptyOutDir: true,
  },
});
