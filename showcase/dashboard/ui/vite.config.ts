import path from "node:path";
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

// Dev server on 127.0.0.1:31090 (the dashboard's +90); /api goes to the dashboard on 127.0.0.1:31000. The dashboard
// accepts only its own Host and Origin (RequestGuard), so the proxy presents them: in development the page's origin
// is the dev server, and the proxy stands in for the dashboard's own page.
// `npm run build` writes dist/, which the dashboard's Gradle build puts in its jar under static/.
const dashboard = "http://127.0.0.1:31000";

export default defineConfig({
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: { "@": path.resolve(import.meta.dirname, "./src") },
  },
  server: {
    host: "127.0.0.1",
    port: 31090,
    strictPort: true,
    proxy: {
      "/api": {
        target: dashboard,
        changeOrigin: true,
        configure: (proxy) => {
          proxy.on("proxyReq", (req) => {
            if (req.getHeader("origin")) req.setHeader("origin", dashboard);
          });
        },
      },
    },
  },
  build: {
    outDir: "dist",
    emptyOutDir: true,
  },
});
