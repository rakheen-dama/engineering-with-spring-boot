import path from "node:path";
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

// Dev server on the app's +90 slot (31190); /api goes to the gateway on 31100 (run.sh up, or bootRun).
// `npm run build` writes dist/, which the gateway's Gradle build puts in its jar under static/.
export default defineConfig({
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: { "@": path.resolve(import.meta.dirname, "./src") },
  },
  server: {
    port: 31190,
    strictPort: true,
    proxy: {
      "/api": "http://localhost:31100",
      "/swagger-ui": "http://localhost:31100",
    },
  },
  build: {
    outDir: "dist",
    emptyOutDir: true,
  },
});
