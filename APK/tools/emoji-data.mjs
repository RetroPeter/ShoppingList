// Builds app/src/main/assets/emoji/emoji.json for the emoji picker from
// Unicode data (Unicode License V3, see app/src/main/assets/emoji/LICENSE.txt):
//   - emoji-test.txt: every fully-qualified emoji, its group and order
//   - CLDR annotations (+ derived ones for sequences): names and search
//     keywords in English and German
// Skin tone variants are left out (the picker shows the default ones).
//
// Usage (Node 18+, no dependencies), from the repo root:
//   node tools/emoji-data.mjs
import { mkdir, writeFile } from "node:fs/promises";

const EMOJI_TEST = "https://unicode.org/Public/emoji/latest/emoji-test.txt";
const CLDR = "https://raw.githubusercontent.com/unicode-org/cldr-json/main/cldr-json";
const OUT = "app/src/main/assets/emoji/emoji.json";
const LANGS = ["en", "de"];
// emoji-test.txt group -> key used by the app (string resources, tab order).
const GROUPS = {
    "Smileys & Emotion": "smileys",
    "People & Body": "people",
    "Animals & Nature": "nature",
    "Food & Drink": "food",
    "Travel & Places": "travel",
    "Activities": "activities",
    "Objects": "objects",
    "Symbols": "symbols",
    "Flags": "flags",
};
const SKIN_TONES = /[\u{1F3FB}-\u{1F3FF}]/u;

async function fetchText(url) {
    const res = await fetch(url);
    if (!res.ok) throw new Error(`${url}: HTTP ${res.status}`);
    return res.text();
}

async function annotations(lang) {
    const merged = {};
    for (const [pkg, dir] of [["cldr-annotations-full", "annotations"], ["cldr-annotations-derived-full", "annotationsDerived"]]) {
        const json = JSON.parse(await fetchText(`${CLDR}/${pkg}/${dir}/${lang}/annotations.json`));
        Object.assign(merged, json[dir].annotations);
    }
    return merged;
}

// CLDR keys come without the emoji presentation selector U+FE0F.
const bare = (emoji) => emoji.replaceAll("\uFE0F", "");

const test = await fetchText(EMOJI_TEST);
const version = test.match(/^# Version: (.+)$/m)[1];
const names = Object.fromEntries(await Promise.all(LANGS.map(async (l) => [l, await annotations(l)])));

const emojis = [];
let group = null;
for (const line of test.split("\n")) {
    const g = line.match(/^# group: (.+)$/);
    if (g) {
        group = GROUPS[g[1]] ?? null;
        continue;
    }
    const m = line.match(/^[0-9A-F ]+;\s*fully-qualified\s*#\s*(\S+)/);
    if (!m || !group) continue;
    const emoji = m[1];
    if (SKIN_TONES.test(emoji)) continue;
    const entry = { e: emoji, g: group };
    const keywords = new Set();
    for (const lang of LANGS) {
        const a = names[lang][bare(emoji)] ?? names[lang][emoji];
        if (!a) continue;
        entry[lang] = a.tts?.[0] ?? "";
        for (const k of [...(a.tts ?? []), ...(a.default ?? [])]) keywords.add(k.toLowerCase());
    }
    if (!entry.en) continue; // nothing to show or search for
    entry.k = [...keywords].join("|");
    emojis.push(entry);
}

await mkdir(OUT.replace(/\/[^/]+$/, ""), { recursive: true });
await writeFile(OUT, JSON.stringify({ version, groups: Object.values(GROUPS), emojis }));
console.log(`${emojis.length} emojis (Unicode ${version}) -> ${OUT}`);
