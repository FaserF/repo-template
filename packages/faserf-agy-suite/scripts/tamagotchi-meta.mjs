/**
 * Shared Tamagotchi moods, unlockable hats (Lv. 1-10), and Zero-G palette SSoT
 * mirrored by `de.faserf:agy-core` and consumed by web/demo showcases.
 */
export const MASCOT_MOODS = [
  { id: "happy", labelEn: "Happy", labelDe: "Fröhlich", accent: "#56b6c2" },
  { id: "focused", labelEn: "Focused", labelDe: "Fokussiert", accent: "#6d8dff" },
  { id: "vibing_music", labelEn: "Vibing", labelDe: "Im Beat", accent: "#7dd3fc" },
  { id: "sleepy_cinema", labelEn: "Sleepy (Cinema)", labelDe: "Kino-Schlummer", accent: "#a855f7" },
  { id: "alert_agent", labelEn: "Agent Alert", labelDe: "Agent-Hinweis", accent: "#fbbf24" },
  { id: "sulky", labelEn: "Sulky", labelDe: "Beleidigt", accent: "#fb7185" },
];

export const MASCOT_HATS = [
  { id: "seasonal_auto", unlockLevel: 1, labelEn: "Seasonal Auto", labelDe: "Jahreszeit" },
  { id: "none", unlockLevel: 1, labelEn: "Minimal", labelDe: "Ohne" },
  { id: "propeller_cap", unlockLevel: 2, labelEn: "Propeller Cap", labelDe: "Propellermütze" },
  { id: "cyber_visor", unlockLevel: 3, labelEn: "Cyber Visor", labelDe: "Cyber-Visor" },
  { id: "dj_headphones", unlockLevel: 4, labelEn: "DJ Headphones", labelDe: "DJ-Kopfhörer" },
  { id: "wizard_hat", unlockLevel: 5, labelEn: "Wizard Hat", labelDe: "Zauberhut" },
  { id: "pirate_bandana", unlockLevel: 6, labelEn: "Pirate Bandana", labelDe: "Piratentuch" },
  { id: "astronaut_helmet", unlockLevel: 7, labelEn: "Astro Dome", labelDe: "Astro-Helm" },
  { id: "halo_crown", unlockLevel: 8, labelEn: "Gold Halo", labelDe: "Heiligenschein" },
  { id: "pixel_shades", unlockLevel: 9, labelEn: "Pixel Shades", labelDe: "Pixel-Brille" },
  { id: "royal_crown", unlockLevel: 10, labelEn: "Royal Crown", labelDe: "Königskrone" },
];
