#!/usr/bin/env node
/**
 * Dynamically update FaserF Dark v3 AGY theme SVGs for current season,
 * local time of day, and live weather (Open-Meteo, no API key, silent offline fallback).
 *
 * Usage:
 *   node update-scene.mjs --auto [--out <plugin-dir>]
 *   node update-scene.mjs --preview <winter|spring|summer|autumn> <dawn|day|dusk|night> <clear|cloudy|rain|snow|storm|fog> [--out <dir>]
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { renderSceneSvgs } from "./scene-svg.mjs";
import { normalizeLang } from "./greetings.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const args = process.argv.slice(2);

function getArg(flag, fallback = "") {
  const idx = args.indexOf(flag);
  return idx >= 0 && args[idx + 1] ? args[idx + 1] : fallback;
}

function resolveSeason(date) {
  const m = date.getMonth() + 1;
  if (m === 12 || m <= 2) return "winter";
  if (m <= 5) return "spring";
  if (m <= 8) return "summer";
  return "autumn";
}

function resolveTime(date) {
  const h = date.getHours();
  if (h >= 5 && h < 8) return "dawn";
  if (h >= 8 && h < 17) return "day";
  if (h >= 17 && h < 21) return "dusk";
  return "night";
}

function mapWmoCode(code) {
  if (code === 0 || code === 1) return "clear";
  if (code === 2 || code === 3) return "cloudy";
  if (code === 45 || code === 48) return "fog";
  if ((code >= 51 && code <= 67) || (code >= 80 && code <= 82)) return "rain";
  if ((code >= 71 && code <= 77) || code === 85 || code === 86) return "snow";
  if (code >= 95) return "storm";
  return "clear";
}

async function fetchWeather() {
  const lat = process.env.FASERF_WEATHER_LAT || "48.1351";
  const lon = process.env.FASERF_WEATHER_LON || "11.5820";
  const url = `https://api.open-meteo.com/v1/forecast?latitude=${encodeURIComponent(lat)}&longitude=${encodeURIComponent(lon)}&current=weather_code`;
  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 5000);
    const res = await fetch(url, { signal: controller.signal });
    clearTimeout(timer);
    if (!res.ok) return null;
    const data = await res.json();
    const code = data?.current?.weather_code;
    return typeof code === "number" ? mapWmoCode(code) : null;
  } catch {
    return null;
  }
}

async function main() {
  const outDir = getArg("--out", path.resolve(__dirname, ".."));
  const name = getArg("--name", process.env.FASERF_USER_NAME || "");
  const systemLocale = Intl.DateTimeFormat().resolvedOptions().locale || "en";
  const lang = normalizeLang(getArg("--lang", process.env.FASERF_LANG || systemLocale));
  const previewIdx = args.indexOf("--preview");
  let season, time, weather;

  if (previewIdx >= 0) {
    season = args[previewIdx + 1] || "winter";
    time = args[previewIdx + 2] || "day";
    weather = args[previewIdx + 3] || "clear";
  } else {
    const now = new Date();
    season = resolveSeason(now);
    time = resolveTime(now);
    weather = (await fetchWeather()) || (season === "winter" ? "snow" : "clear");
  }

  const assetsDir = path.join(outDir, "assets");
  const statePath = path.join(outDir, ".scene-state.json");
  const state = { season, time, weather, name, lang };

  if (previewIdx < 0 && fs.existsSync(statePath)) {
    try {
      const prev = JSON.parse(fs.readFileSync(statePath, "utf8"));
      if (prev.season === season && prev.time === time && prev.weather === weather && prev.name === name && prev.lang === lang) {
        console.log(`[scene] unchanged (${season}/${time}/${weather}/${lang})`);
        return;
      }
    } catch {
      // Regenerate on corrupt cache
    }
  }

  const { homeSvg, chatSvg, chatColumnSvg } = renderSceneSvgs(state);
  fs.mkdirSync(assetsDir, { recursive: true });
  fs.writeFileSync(path.join(assetsDir, "home.svg"), homeSvg, "utf8");
  fs.writeFileSync(path.join(assetsDir, "chat.svg"), chatSvg, "utf8");
  fs.writeFileSync(path.join(assetsDir, "chat-column.svg"), chatColumnSvg, "utf8");
  fs.writeFileSync(statePath, `${JSON.stringify({ ...state, updatedAt: new Date().toISOString() }, null, 2)}\n`, "utf8");
  console.log(`[scene] updated -> ${assetsDir} (${season}/${time}/${weather})`);
}

main();
