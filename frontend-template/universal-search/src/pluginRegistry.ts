// SPDX-License-Identifier: MIT
import type { InAppDeepSearchTarget, SearchCommandDef } from "./types.js";

export interface SearchPluginExtension {
  pluginSlug: string;
  displayName: string;
  enabledByDefault?: boolean;
  priority?: number;
  scopes?: string[];
  commands?: SearchCommandDef[];
  deepSearchTargets?: InAppDeepSearchTarget[];
  synonyms?: Record<string, string[]>;
  supportsInstantAnswers?: boolean;
}

export interface SearchPluginStatus {
  pluginSlug: string;
  displayName: string;
  enabled: boolean;
  priority: number;
  commandCount: number;
  deepSearchCount: number;
  supportsInstantAnswers: boolean;
}

/**
 * HA-integration-style plugin registry for Universal Search (TS/Web mirror of Kotlin/Python).
 */
export class SearchPluginRegistry {
  private extensions = new Map<string, SearchPluginExtension>();
  private enabledMap = new Map<string, boolean>();

  constructor(initialDisabledSlugs: string[] = []) {
    for (const slug of initialDisabledSlugs) {
      this.enabledMap.set(slug.trim().toLowerCase(), false);
    }
  }

  register(ext: SearchPluginExtension): void {
    const slug = ext.pluginSlug.trim().toLowerCase();
    if (!slug) throw new Error("pluginSlug must not be empty");
    this.extensions.set(slug, { ...ext, pluginSlug: slug });
    if (!this.enabledMap.has(slug)) {
      this.enabledMap.set(slug, ext.enabledByDefault ?? true);
    }
  }

  unregister(pluginSlug: string): boolean {
    return this.extensions.delete(pluginSlug.trim().toLowerCase());
  }

  setEnabled(pluginSlug: string, enabled: boolean): void {
    this.enabledMap.set(pluginSlug.trim().toLowerCase(), enabled);
  }

  isEnabled(pluginSlug: string): boolean {
    const slug = pluginSlug.trim().toLowerCase();
    return this.enabledMap.get(slug) ?? this.extensions.get(slug)?.enabledByDefault ?? false;
  }

  listExtensions(): SearchPluginStatus[] {
    return Array.from(this.extensions.values())
      .sort((a, b) => (b.priority ?? 50) - (a.priority ?? 50))
      .map((ext) => ({
        pluginSlug: ext.pluginSlug,
        displayName: ext.displayName,
        enabled: this.isEnabled(ext.pluginSlug),
        priority: ext.priority ?? 50,
        commandCount: ext.commands?.length ?? 0,
        deepSearchCount: ext.deepSearchTargets?.length ?? 0,
        supportsInstantAnswers: Boolean(ext.supportsInstantAnswers),
      }));
  }

  getCustomCommands(): SearchCommandDef[] {
    const seen = new Set<string>();
    const out: SearchCommandDef[] = [];
    for (const ext of this.activeSorted()) {
      for (const cmd of ext.commands ?? []) {
        const key = cmd.command.toLowerCase();
        if (!seen.has(key)) {
          seen.add(key);
          out.push(cmd);
        }
      }
    }
    return out;
  }

  getActiveDeepSearchTargets(): InAppDeepSearchTarget[] {
    const seen = new Set<string>();
    const out: InAppDeepSearchTarget[] = [];
    for (const ext of this.activeSorted()) {
      for (const target of ext.deepSearchTargets ?? []) {
        const key = target.id.toLowerCase();
        if (!seen.has(key)) {
          seen.add(key);
          out.push(target);
        }
      }
    }
    return out;
  }

  getExtraSynonyms(): Record<string, string[]> {
    const merged: Record<string, Set<string>> = {};
    for (const ext of this.activeSorted()) {
      for (const [k, vals] of Object.entries(ext.synonyms ?? {})) {
        const key = k.trim().toLowerCase();
        if (!key) continue;
        merged[key] ??= new Set();
        for (const v of vals) {
          const clean = v.trim().toLowerCase();
          if (clean) merged[key].add(clean);
        }
      }
    }
    const out: Record<string, string[]> = {};
    for (const [k, set] of Object.entries(merged)) out[k] = Array.from(set);
    return out;
  }

  private activeSorted(): SearchPluginExtension[] {
    return Array.from(this.extensions.values())
      .filter((ext) => this.isEnabled(ext.pluginSlug))
      .sort((a, b) => (b.priority ?? 50) - (a.priority ?? 50));
  }
}
