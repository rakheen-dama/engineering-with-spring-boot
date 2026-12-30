import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

// WCAG AA in both themes: 4.5:1 for text, 3:1 for what is drawn.
const css = readFileSync(new URL("../../src/index.css", import.meta.url), "utf8");
const block = (selector: string) => Object.fromEntries([...css.slice(css.indexOf(`\n${selector} {`)).split("}")[0].matchAll(/--([\w-]+):\s*(#[0-9a-f]{6})/g)].map(([, k, v]) => [k, v]));
const light = block(":root");
const dark = { ...light, ...block(':root[data-theme="dark"]') };
const luminance = (hex: string) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255).map((c) => (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4)).reduce((sum, c, i) => sum + c * [0.2126, 0.7152, 0.0722][i], 0);
const contrast = (a: string, b: string) => (Math.max(luminance(a), luminance(b)) + 0.05) / (Math.min(luminance(a), luminance(b)) + 0.05);

for (const [name, theme] of [["light", light], ["dark", dark]] as const)
  test(`colours: ${name}`, () => {
    const enough = (over: string, under: string, least: number) => assert.ok(contrast(theme[over], theme[under]) >= least, `${over} on ${under}: ${contrast(theme[over], theme[under]).toFixed(2)}`);
    for (const under of ["bg", "surface", "surface-muted"]) for (const over of ["text", "text-muted"]) enough(over, under, 4.5);
    for (const under of ["bg", "surface"]) for (const over of ["ok", "warn", "error", "info", "pending"]) enough(over, under, 4.5);
    enough("on-paint", "paint", 4.5);
    enough("text", "stone", 4.5);
    for (const over of ["chalk", "chalk-soft", "shard-0", "shard-1", "shard-2"]) enough(over, "asphalt", 4.5);
    // Focus, fields, the lines under links, and the cars.
    for (const under of ["bg", "surface"]) for (const over of ["accent", "field", "paint-front"]) enough(over, under, 3);
    enough("paint", "asphalt", 3);
  });
