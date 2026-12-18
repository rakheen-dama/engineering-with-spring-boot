# Copperbell QA (Playwright)

From `showcase/templates/qa`. The journeys (`journeys/`, one spec per journey of `../ACCEPTANCE.md`) are still to be written.

`card-frame/` checks the card fields in a real browser without the app: `card.html` and `card.js` from card-vault, across
the two origins they will be used on. Run it after changing them (ports 31100 and 31140 must be free):

```bash
npm ci && npx playwright install chromium        # once
npx playwright test -c card-frame/playwright.config.ts
```
