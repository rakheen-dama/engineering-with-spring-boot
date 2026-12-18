import path from "node:path";
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig, type Plugin } from "vite";

// Dev server on 127.0.0.1:31090 (the dashboard's +90); /api goes to the dashboard on 127.0.0.1:31000. The dashboard
// accepts only its own Host and Origin (RequestGuard), so the proxy presents them: in development the page's origin
// is the dev server, and the proxy stands in for the dashboard's own page. It must therefore refuse every other page
// first: a request to /api from any origin but the dev server's own (another port on 127.0.0.1 included) is answered
// 403 before it reaches the proxy, and CORS is off, so no other page gets a preflight through.
// `npm run build` writes dist/, which the dashboard's Gradle build puts in its jar under static/.
const dashboard = "http://127.0.0.1:31000";
const devPort = 31090;
const devOrigins = new Set([`http://127.0.0.1:${devPort}`, `http://localhost:${devPort}`]);

function onlyTheDevPage(): Plugin {
  return {
    name: "showcase-dashboard-only-the-dev-page",
    configureServer(server) {
      // Added here (not in a returned function), so it runs before Vite's own middlewares, the proxy among them.
      server.middlewares.use("/api", (req, res, next) => {
        const origin = req.headers.origin;
        const site = req.headers["sec-fetch-site"];
        const foreignOrigin = origin !== undefined && !devOrigins.has(origin.toLowerCase());
        const foreignSite = site === "cross-site" || site === "same-site";
        if (foreignOrigin || foreignSite) {
          res.statusCode = 403;
          res.setHeader("Content-Type", "application/problem+json");
          res.end(JSON.stringify({ type: "about:blank", title: "Forbidden", status: 403,
            detail: "the dev server proxies /api only for its own page" }));
          return;
        }
        next();
      });
    },
  };
}

export default defineConfig({
  plugins: [onlyTheDevPage(), react(), tailwindcss()],
  resolve: {
    alias: { "@": path.resolve(import.meta.dirname, "./src") },
  },
  server: {
    host: "127.0.0.1",
    port: devPort,
    strictPort: true,
    cors: false,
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
