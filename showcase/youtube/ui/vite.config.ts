import path from "node:path";
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

// Dev server on the app's +90 slot (31190); /api goes to the app on 31100 (run.sh up, or bootRun).
// `npm run build` writes dist/, which the app's Gradle build puts in its jar under static/.
const api = process.env.API_TARGET ?? "http://localhost:31100";

export default defineConfig({
  plugins: [react(), tailwindcss()],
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
    chunkSizeWarningLimit: 1100, // half of it is hls.js, which has to be there when the network is bad
  },
});
