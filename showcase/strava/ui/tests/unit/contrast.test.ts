import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

// WCAG AA in both themes: 4.5:1 for text, 3:1 for what is drawn.
const css = (file: string) => readFileSync(new URL(`../../src/${file}`, import.meta.url), "utf8");
const block = (text: string, selector: string) => Object.fromEntries([...text.slice(text.lastIndexOf(`\n${selector} {`)).split("}")[0].matchAll(/--([\w-]+):\s*(#[0-9a-f]{6})/g)].map(([, k, v]) => [k, v]));
const light = { ...block(css("tokens.css").replace(/@media[\s\S]*/, ""), ":root"), ...block(css("index.css").replace(/@media \(min[\s\S]*/, ""), ":root") };
const dark = { ...light, ...block(css("tokens.css"), ':root[data-theme="dark"]'), ...block(css("index.css"), ':root[data-theme="dark"]') };
const luminance = (hex: string) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((c) => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4)).reduce((sum, c, i) => sum + c * [0.2126, 0.7152, 0.0722][i], 0);
const contrast = (a: string, b: string) => (Math.max(luminance(a), luminance(b)) + 0.05) / (Math.min(luminance(a), luminance(b)) + 0.05);

for (const [name, theme] of [["light", light], ["dark", dark]] as [string, Record<string, string>][])
  test(`colours: ${name}`, () => {
    for (const ground of ["bg", "surface", "surface-muted"]) for (const text of ["text", "text-muted", "accent", "error", "ok"]) assert.ok(contrast(theme[text], theme[ground]) >= 4.5, `${text} on ${ground}: ${contrast(theme[text], theme[ground]).toFixed(2)}`);
    assert.ok(contrast(theme["accent-contrast"], theme.accent) >= 4.5);
    for (let i = 0; i < 5; i++) {
      for (const ground of ["bg", "surface"]) assert.ok(contrast(theme[`paint-${i}`], theme[ground]) >= 3, `paint ${i} on ${ground}`);
      assert.ok(contrast(light[`paint-${i}`], theme.fleece) >= 3, `paint ${i} on the fleece`);
    }
    for (const tone of ["warn", "info"]) assert.ok(contrast(theme[tone], theme.surface) >= 3, tone);
  });
