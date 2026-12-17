# Showcase UI kit

One look for every showcase app, so the 13 apps read as one body of work. Each app
**copies** `tokens.css` into its `ui/` (apps stay stand-alone); don't import across apps.

## Stack

React + Vite + TypeScript, Tailwind CSS, shadcn/ui components (copied into the app by its
CLI, so they're plain source). Check current versions when creating an app and pin them.
Fetch data with plain `fetch` wrapped in one small `api.ts` per app; add TanStack Query
only if an app needs caching or polling across many screens.

## Design language

- **Calm and technical.** Neutral greys, one accent colour (`--accent`), generous white
  space, nothing decorative. The data is the interesting part.
- **Light and dark** themes from `tokens.css`, following the system setting, with a toggle in
  the header.
- **Type:** the system UI font stack for text, a monospace stack for ids, keys and JSON.
  No web-font downloads, so the app works offline.
- **Layout:** a top bar (app name, environment badge `local` / `k3d`, theme toggle, link to
  the lesson module), then content. Wide data views use a two-column layout: a list on the
  left, details on the right.
- **Status** is always colour **plus** a word (never colour alone): `--ok`, `--warn`,
  `--error`, `--info`, `--pending` badges.
- **Motion:** only to show change (a new row flashes, a counter ticks). Respect
  `prefers-reduced-motion`.

## Components every app tends to need

Status badge, data table (sortable, empty and loading states), timeline (for anything with
steps: deliveries, payments, jobs, orders), key-value details card, JSON viewer
(collapsible, monospace), toast notifications, confirm dialog for destructive actions,
"traffic generator" control (start/stop, rate slider) for apps whose story is load.

## The "Behind the scenes" panel (every screen)

A collapsible drawer at the bottom, closed by default, that shows what the backend just
did. It makes the UI double as a teaching tool and as video material.

- **Request log:** the last 20 API calls, each with method, path, status, duration and
  **trace id**, linking to Jaeger (`http://localhost:<port_base+30>/trace/<id>` locally; the
  k3d URL on k3d).
- **The trace id comes from the response header `X-Trace-Id`.** The entry point adds it to
  every API response (a small filter that reads the current span). The UI reads it in `api.ts`.
- **App-specific facts** the backend returns on purpose, for example "served from cache",
  "hold expires in 9:42", "delivery attempt 3 of 8", "lag 120 ms". Keep them small and honest.
- Never shows secrets or personal data.

## Accessibility

Keyboard reachable, visible focus, labels on every input, contrast at WCAG AA in both
themes (the tokens are chosen for it; check any new colour).
