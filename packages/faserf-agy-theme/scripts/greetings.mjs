/**
 * Generic, user-agnostic i18n greetings for FaserF Dark v5.
 * Default language: "en". No hardcoded usernames.
 */

const TIME_GREET = {
  en: { dawn: "Good morning", day: "Ready to build", dusk: "Good evening", night: "Late-night flow" },
  de: { dawn: "Guten Morgen", day: "Bereit zum Bauen", dusk: "Guten Abend", night: "Nachtschicht aktiv" },
};

const WEATHER_LINE = {
  en: {
    clear: "Clear skies · smooth zero-G ahead",
    cloudy: "Cloudy outside · sharp focus inside",
    rain: "Rainy outside · cozy builds inside",
    snow: "Snowfall outside · warm coffee inside",
    storm: "Storm vibes · shipping cleanly",
    fog: "Foggy outside · crisp diffs inside",
  },
  de: {
    clear: "Klarer Himmel · volle Gravitation voraus",
    cloudy: "Wolkig draußen · Fokus drinnen",
    rain: "Regen draußen · trocken & im Flow drinnen",
    snow: "Schnee draußen · gemütlich coden",
    storm: "Gewitter draußen · PRs landen sauber",
    fog: "Nebel draußen · klare Logs drinnen",
  },
};

const SEASON_TAG = {
  en: {
    winter: "Winter mode · Royal Cobalt",
    spring: "Spring energy · Fresh builds",
    summer: "Summer vibes · Smooth flow",
    autumn: "Autumn focus · Clean code ahead",
  },
  de: {
    winter: "Winter-Modus · Royal Cobalt",
    spring: "Frühlings-Energie · Frische Builds",
    summer: "Sommer-Vibes · Alles im Flow",
    autumn: "Herbst-Fokus · Sauberer Code",
  },
};

export function normalizeLang(raw) {
  const s = String(raw || "").toLowerCase().trim();
  if (s.startsWith("de")) return "de";
  return "en";
}

export function buildGreetings({ name = "", lang = "en", season = "winter", time = "day", weather = "clear" } = {}) {
  const safeLang = normalizeLang(lang);
  const cleanName = String(name || "").trim();
  const baseTime = TIME_GREET[safeLang][time] || TIME_GREET[safeLang].day;
  const g1 = cleanName ? `${baseTime}, ${cleanName}` : baseTime;
  const g2 = WEATHER_LINE[safeLang][weather] || WEATHER_LINE[safeLang].clear;
  const g3 = SEASON_TAG[safeLang][season] || SEASON_TAG[safeLang].winter;
  return [g1, g2, g3];
}
