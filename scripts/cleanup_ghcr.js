#!/usr/bin/env node
/**
 * Universal GHCR Container Image Cleanup (ported & generalized from CUSM).
 * Keeps ALL stable tags (latest/stable/vX.Y.Z), newest beta, newest dev,
 * and protects untagged multi-arch child manifests created within 10 minutes
 * of any kept version.
 *
 * Env:
 *   GITHUB_REPOSITORY_OWNER (required)
 *   GHCR_PACKAGE_NAME       (optional; defaults to repo name from GITHUB_REPOSITORY)
 *   DRY_RUN=true            (optional; log deletions without calling DELETE)
 */
const { execSync } = require("node:child_process");

function runGh(command) {
  try {
    return execSync(`gh ${command}`, { encoding: "utf8" }).trim();
  } catch (e) {
    console.error(`Failed gh command: ${command}`, e.message);
    return null;
  }
}

function parseVersions(raw) {
  const trimmed = raw.trim();
  if (!trimmed) return [];
  const parts = trimmed.split(/\r?\n\r?\n|\r?\n(?=\[)/);
  let out = [];
  for (const part of parts) {
    if (part.trim()) out = out.concat(JSON.parse(part));
  }
  return out;
}

function main() {
  const owner = (process.env.GITHUB_REPOSITORY_OWNER || "").toLowerCase();
  const pkg =
    process.env.GHCR_PACKAGE_NAME ||
    (process.env.GITHUB_REPOSITORY || "").split("/")[1] ||
    "";
  const dryRun = process.env.DRY_RUN === "true";

  if (!owner || !pkg) {
    console.error("GITHUB_REPOSITORY_OWNER and GHCR_PACKAGE_NAME (or GITHUB_REPOSITORY) are required.");
    process.exit(1);
  }

  const userJson = runGh(`api users/${owner}`);
  if (!userJson) process.exit(1);
  const prefix = JSON.parse(userJson).type === "Organization" ? `orgs/${owner}` : `users/${owner}`;

  const versionsRaw = runGh(`api ${prefix}/packages/container/${pkg.toLowerCase()}/versions --paginate`);
  if (!versionsRaw) {
    console.log(`No package versions found for ghcr.io/${owner}/${pkg}.`);
    return;
  }

  const versions = parseVersions(versionsRaw);
  const isStable = (t) => t === "stable" || t === "latest" || /^v\d+\.\d+\.\d+$/.test(t);
  const isBeta = (t) => t === "beta" || /^v\d+\.\d+\.\d+b\d+$/.test(t);
  const isDev = (t) => t === "dev" || t.includes("dev");

  const stable = [];
  const beta = [];
  const dev = [];
  const untagged = [];

  for (const v of versions) {
    const tags = v.metadata?.container?.tags || [];
    if (tags.length === 0) untagged.push(v);
    else if (tags.some(isStable)) stable.push(v);
    else if (tags.some(isBeta)) beta.push(v);
    else if (tags.some(isDev)) dev.push(v);
    else untagged.push(v);
  }

  const byNewest = (a, b) => new Date(b.created_at) - new Date(a.created_at);
  beta.sort(byNewest);
  dev.sort(byNewest);

  const kept = [...stable];
  if (beta.length > 0) kept.push(beta[0]);
  if (dev.length > 0) kept.push(dev[0]);
  const keptTimes = kept.map((v) => new Date(v.created_at).getTime());
  const isProtected = (v) =>
    keptTimes.some((t) => Math.abs(t - new Date(v.created_at).getTime()) < 600_000);

  const toDelete = [
    ...untagged.filter((v) => !isProtected(v)),
    ...beta.slice(1),
    ...dev.slice(1),
  ];

  console.log(`ghcr.io/${owner}/${pkg}: total=${versions.length}, stable=${stable.length}, delete=${toDelete.length}`);
  for (const v of toDelete) {
    if (dryRun) {
      console.log(`[DRY-RUN] Would delete version ${v.id}`);
    } else {
      runGh(`api --method DELETE ${prefix}/packages/container/${pkg.toLowerCase()}/versions/${v.id}`);
    }
  }
}

main();
