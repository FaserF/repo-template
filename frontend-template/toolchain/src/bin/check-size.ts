#!/usr/bin/env node
/**
 * faserf-check-size - Brotli size budget gate for prebuilt bundles (replaces scripts/check-size.mjs).
 *
 * Usage:
 *   faserf-check-size <file>=<maxBrKb>[:label] [...]
 *   faserf-check-size                      # reads package.json "faserf.sizeBudgets"
 *
 * package.json:
 *   "faserf": { "sizeBudgets": [{ "file": "../custom_components/x/static/panel/x-panel.js", "maxKb": 95, "label": "panel" }] }
 *
 * Requires `<file>.br` and `<file>.gz` sidecars (emitted by defineHaPanelConfig).
 */
import { existsSync, readFileSync, statSync } from "node:fs";
import { resolve } from "node:path";

export interface SizeBudget {
  file: string;
  maxKb: number;
  label?: string;
}

export function parseBudgetArg(arg: string): SizeBudget {
  const m = arg.match(/^(.+)=(\d+(?:\.\d+)?)(?::(.+))?$/);
  if (!m) throw new Error(`Invalid budget "${arg}" (expected <file>=<maxBrKb>[:label])`);
  return { file: m[1], maxKb: Number(m[2]), label: m[3] };
}

export function readPackageBudgets(cwd: string): SizeBudget[] {
  const pkgPath = resolve(cwd, "package.json");
  if (!existsSync(pkgPath)) return [];
  const pkg = JSON.parse(readFileSync(pkgPath, "utf-8")) as { faserf?: { sizeBudgets?: SizeBudget[] } };
  return pkg.faserf?.sizeBudgets ?? [];
}

/** Returns the list of failure messages (empty = pass). */
export function checkBudgets(budgets: SizeBudget[], cwd: string, log = console.log): string[] {
  const failures: string[] = [];
  for (const { file, maxKb, label } of budgets) {
    const name = label ?? file;
    const br = resolve(cwd, `${file}.br`);
    const gz = resolve(cwd, `${file}.gz`);
    if (!existsSync(br) || !existsSync(gz)) {
      failures.push(`${name}: missing compressed bundle (${file}.br / .gz)`);
      continue;
    }
    const brKb = statSync(br).size / 1024;
    const gzKb = statSync(gz).size / 1024;
    log(`${name}: ${brKb.toFixed(2)} KB br (budget ${maxKb} KB), gz=${gzKb.toFixed(2)} KB`);
    if (brKb > maxKb) failures.push(`${name}: bundle exceeds ${maxKb} KB Brotli budget`);
  }
  return failures;
}

function main(): void {
  const cwd = process.cwd();
  const args = process.argv.slice(2);
  const budgets = args.length ? args.map(parseBudgetArg) : readPackageBudgets(cwd);
  if (!budgets.length) {
    console.error('faserf-check-size: no budgets (pass <file>=<kb> or set package.json "faserf.sizeBudgets")');
    process.exit(1);
  }
  const failures = checkBudgets(budgets, cwd);
  for (const f of failures) console.error(f);
  process.exit(failures.length ? 1 : 0);
}

const invokedPath = process.argv[1] ? resolve(process.argv[1]) : "";
if (invokedPath.endsWith("check-size.js") || invokedPath.endsWith("faserf-check-size")) {
  main();
}
