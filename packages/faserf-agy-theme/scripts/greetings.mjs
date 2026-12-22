/**
 * Dynamic localized greeting messages for the FaserF Dark v4 Zero-G Mascot.
 */

const TIME_GREET = {
  de: {
    dawn: "Guten Morgen",
    day: "Hey",
    dusk: "Guten Abend",
    night: "Nachtschicht",
  },
  en: {
    dawn: "Good morning",
    day: "Hey",
    dusk: "Good evening",
    night: "Late night",
  },
};

const WEATHER_LINE = {
  de: {
    clear: "Klarer Himmel — volle Gravitation voraus",
    cloudy: "Wolkig draußen, Zero-G drinnen",
    rain: "Draußen regnet's — drinnen trocken & fokus",
    snow: "Schnee draußen — gemütlich coden",
    storm: "Gewitter-Vibes — wir schicken PRs",
    fog: "Nebel draußen, klare Logs drinnen",
  },
  en: {
    clear: "Clear skies — smooth zero-G ahead",
    cloudy: "Cloudy outside, sharp focus inside",
    rain: "Rainy outside — cozy builds inside",
    snow: "Snowfall outside — warm coffee inside",
    storm: "Storm vibes — shipping cleanly",
    fog: "Foggy outside, crisp diffs inside",
  },
};

const SEASON_TAG = {
  de: {
    winter: "Winter-Modus · Royal Cobalt",
    spring: "Frühlings-Energie · Bereit zum Bauen",
    summer: "Sommer-Vibes · Alles im Flow",
    autumn: "Herbst-Focus · Zeit für sauberen Code",
  },
  en: {
    winter: "Winter mode · Royal Cobalt",
    spring: "Spring energy · Ready to build",
    summer: "Summer vibes · In the flow",
    autumn: "Autumn focus · Crisp code ahead",
  },
};

export function buildGreetings({ name = "Fabian", lang = "de", season = "winter", time = "day", weather = "clear" } = {}) {
  const safeLang = lang === "en" ? "en" : "de";
  const safeName = String(name || "Fabian").replace(/[<>&"]/g, "").trim() || "Fabian";
  const g1 = `${TIME_GREET[safeLang][time] || TIME_GREET[safeLang].day}, ${safeName}!`;
  const g2 = WEATHER_LINE[safeLang][weather] || WEATHER_LINE[safeLang].clear;
  const g3 = SEASON_TAG[safeLang][season] || SEASON_TAG[safeLang].winter;
  return [g1, g2, g3];
}
