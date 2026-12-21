import fs from 'node:fs';
import path from 'node:path';
import { generateDynamicChangelogFile } from '../fetch-changelog.mjs';
import { normalizeMarkdownFile } from './docs.mjs';

export async function ingestRootFiles({
  includeRoot,
  sourceDir,
  docsDest,
  githubRepository,
  ctx,
  basePrefix,
  resolvedBranch,
  enableAlerts,
  validSlugs,
  ingestedPages,
}) {
  if (includeRoot.changelog) {
    const wroteChangelog = await generateDynamicChangelogFile({
      sourceDir,
      docsDest,
      repoSlug: githubRepository || (ctx.owner && ctx.repo ? `${ctx.owner}/${ctx.repo}` : ''),
      repoUrl: ctx.repoUrl,
      basePrefix,
      branch: resolvedBranch,
      token: process.env.GITHUB_TOKEN || '',
    });
    if (wroteChangelog) {
      validSlugs.add('changelog');
      ingestedPages.push({ slug: 'changelog', title: 'Changelog' });
    }
  }

  if (includeRoot.security && fs.existsSync(path.join(sourceDir, 'SECURITY.md'))) {
    normalizeMarkdownFile(path.join(sourceDir, 'SECURITY.md'), path.join(docsDest, 'security.md'), {
      currentRelDir: '.',
      basePrefix,
      repoUrl: ctx.repoUrl,
      branch: resolvedBranch,
      docsDir: '.',
      enableAlerts,
      overrideTitle: 'Security Policy',
    });
    validSlugs.add('security');
    ingestedPages.push({ slug: 'security', title: 'Security Policy' });
  }
}
