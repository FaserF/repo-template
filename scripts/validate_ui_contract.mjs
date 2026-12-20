#!/usr/bin/env node
/**
 * Centralized FaserF UI/UX Contract Validator (v5.0)
 * Modes: astro | pages | addon-ui | ha-panel | web-spa
 */
import fs from "node:fs";
import path from "node:path";

const args = process.argv.slice(2);
const distIdx = args.indexOf("--dist");
const distDir = path.resolve(distIdx >= 0 && args[distIdx + 1] ? args[distIdx + 1] : "dist");
const modeIdx = args.indexOf("--mode");
const mode = modeIdx >= 0 && args[modeIdx + 1] ? args[modeIdx + 1] : "astro";

const indexHtmlPath = path.join(distDir, "index.html");
if (!fs.existsSync(indexHtmlPath)) {
  console.error(`❌ UI Contract FAIL: missing ${indexHtmlPath}`);
  process.exit(1);
}

const html = fs.readFileSync(indexHtmlPath, "utf-8");
const errors = [];

const requireMatch = (label, pattern) => {
  if (!pattern.test(html)) {
    errors.push(`Missing ${label}`);
  }
};

// Baseline HTML quality for all modes
requireMatch("UTF-8 charset meta", /<meta\s+charset=["']?utf-8["']?/i);
requireMatch("responsive viewport meta", /name=["']viewport["']/i);
if (/\{\{[A-Z_]+\}\}|__TODO__|FIXME_PLACEHOLDER/.test(html)) {
  errors.push("Found unreplaced template placeholder in index.html");
}

// Single <h1> and single <footer> structural checks
const h1Count = (html.match(/<h1\b/gi) || []).length;
if (h1Count > 1) {
  errors.push(`Expected at most 1 <h1> element, found ${h1Count}`);
}
const footerCount = (html.match(/<footer\b/gi) || []).length;
if (footerCount > 1) {
  errors.push(`Expected at most 1 <footer> element, found ${footerCount}`);
}

// Mandatory footer & v5 contract items (astro & pages)
if (mode === "astro" || mode === "pages") {
  requireMatch("v5 theme attribute (data-faserf-theme)", /data-faserf-theme/);
  requireMatch("web app manifest link (<link rel=\"manifest\">)", /<link\b[^>]*rel=["']manifest["']/i);
  requireMatch("GitHub repository link (data-faserf-footer-repo)", /data-faserf-footer-repo/);
  requireMatch("GitHub @FaserF profile link (github.com/FaserF)", /https:\/\/github\.com\/FaserF["']/);
  requireMatch("Sponsor / Donate link (sponsor.html or github.com/sponsors/FaserF)", /sponsor\.html|github\.com\/sponsors\/FaserF/);
  requireMatch("repo-template design attribution link", /https:\/\/github\.com\/FaserF\/repo-template/);
  requireMatch("AI transparency notice (data-faserf-ai-notice)", /data-faserf-ai-notice/);
  if (footerCount !== 1) {
    errors.push(`Expected exactly 1 <footer> in ${mode} mode, found ${footerCount}`);
  }
}

// Full Astro shell contract
if (mode === "astro") {
  requireMatch(
    "ThemeSelect / theme switch control",
    /faserf-theme-(?:switch|select|toggle)|data-faserf-theme-select|ThemeSelect/i
  );
  requireMatch("dynamic language dropdown (faserf-lang-trigger)", /faserf-lang-trigger/);
  requireMatch("dynamic language menu (faserf-lang-menu)", /faserf-lang-menu/);
  requireMatch("desktop navbar (faserf-navbar)", /faserf-navbar/);
  requireMatch("mobile bottom pill dock (faserf-bottom-dock)", /faserf-bottom-dock/);
}

if (mode === "addon-ui" || mode === "web-spa") {
  requireMatch("root mount node or semantic main landmark", /id=["'](?:root|app)["']|<main/i);
}

if (errors.length > 0) {
  console.error(`❌ UI Contract FAIL (${errors.length} violation(s)) in ${distDir}:`);
  for (const err of errors) console.error(`   - ${err}`);
  process.exit(1);
}

console.log(`✅ UI Contract PASS (mode=${mode}) in ${distDir}`);
