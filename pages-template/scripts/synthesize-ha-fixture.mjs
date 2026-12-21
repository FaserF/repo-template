#!/usr/bin/env node
/**
 * Dynamic HA Integration Demo Fixture Synthesizer.
 * Introspects manifest.json, strings.json/translations, frontend/panel.py, and entity
 * platform Python files to generate a realistic, schema-valid demo-data.json whenever
 * a repo lacks a custom tests/fixtures/demo-data.json (or fills missing fields).
 */

import fs from 'node:fs';
import path from 'node:path';

function readJsonSafe(filePath) {
  try {
    return JSON.parse(fs.readFileSync(filePath, 'utf-8'));
  } catch {
    return null;
  }
}

function readTextSafe(filePath) {
  try {
    return fs.readFileSync(filePath, 'utf-8');
  } catch {
    return '';
  }
}

function slugify(str) {
  return String(str || '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '') || 'item';
}

function titleCase(str) {
  return String(str || '')
    .replace(/[_-]+/g, ' ')
    .replace(/\b\w/g, (c) => c.toUpperCase())
    .trim();
}

export function parsePanelMeta(compDir, domain) {
  const panelPy = path.join(compDir, 'frontend', 'panel.py');
  const txt = readTextSafe(panelPy);
  const grab = (name) => {
    const m = txt.match(new RegExp(`${name}\\s*(?::[^=]+)?=\\s*["']([^"']+)["']`));
    return m ? m[1].trim() : '';
  };
  const staticDir = path.join(compDir, 'static', 'panel');
  let staticEntry = grab('PANEL_ENTRY');
  if (!staticEntry && fs.existsSync(staticDir)) {
    const jsFile = fs.readdirSync(staticDir).find((f) => f.endsWith('.js') && !f.endsWith('.map'));
    if (jsFile) staticEntry = jsFile;
  }
  const element = grab('PANEL_ELEMENT') || `${domain.replace(/_/g, '-')}-panel`;
  const title = grab('PANEL_TITLE') || titleCase(domain);
  return {
    domain: grab('DOMAIN') || domain,
    element,
    entry: staticEntry || `${domain.replace(/_/g, '-')}-panel.js`,
    title,
    staticDir: fs.existsSync(staticDir) ? staticDir : '',
  };
}

function flattenOptionsTranslations(stringsJson, domain) {
  const resources = {};
  const opts = stringsJson?.options?.step;
  if (!opts || typeof opts !== 'object') return resources;
  for (const [stepId, stepVal] of Object.entries(opts)) {
    if (!stepVal || typeof stepVal !== 'object') continue;
    if (stepVal.title) resources[`component.${domain}.options.step.${stepId}.title`] = String(stepVal.title);
    if (stepVal.description) {
      resources[`component.${domain}.options.step.${stepId}.description`] = String(stepVal.description);
    }
    for (const [k, v] of Object.entries(stepVal.data || {})) {
      resources[`component.${domain}.options.step.${stepId}.data.${k}`] = String(v);
    }
    for (const [k, v] of Object.entries(stepVal.data_description || {})) {
      resources[`component.${domain}.options.step.${stepId}.data_description.${k}`] = String(v);
    }
  }
  return resources;
}

function buildOptionsFlowFromStrings(stringsJson, domain) {
  const initData = stringsJson?.options?.step?.init?.data;
  if (!initData || typeof initData !== 'object') {
    return {
      flow_id: `${domain}_demo_flow`,
      type: 'form',
      step_id: 'init',
      data_schema: [
        { name: 'scan_interval', type: 'integer', default: 30, description: { suggested_value: 30 } },
        { name: 'enable_notifications', type: 'boolean', default: true, description: { suggested_value: true } },
      ],
    };
  }
  const fields = Object.keys(initData).slice(0, 10).map((name) => {
    const lower = name.toLowerCase();
    if (/enable|disable|show|auto|use_|allow|debug|notify|ssl|verify/.test(lower)) {
      return { name, type: 'boolean', default: true, description: { suggested_value: true } };
    }
    if (/interval|timeout|port|limit|max|min|days|hours|minutes|count|threshold/.test(lower)) {
      return { name, type: 'integer', default: 15, description: { suggested_value: 15 } };
    }
    return { name, type: 'string', default: `demo_${name}`, description: { suggested_value: `demo_${name}` } };
  });
  return {
    flow_id: `${domain}_demo_flow`,
    type: 'form',
    step_id: 'init',
    data_schema: fields,
  };
}

function extractEntityKeysFromStrings(stringsJson) {
  const found = [];
  const entityMap = stringsJson?.entity;
  if (!entityMap || typeof entityMap !== 'object') return found;
  for (const [platform, items] of Object.entries(entityMap)) {
    if (!items || typeof items !== 'object') continue;
    for (const [key, meta] of Object.entries(items)) {
      const name = typeof meta === 'object' && meta?.name ? String(meta.name) : titleCase(key);
      found.push({ platform, key: slugify(key), name });
    }
  }
  return found;
}

function extractKeysFromPlatformPy(compDir) {
  const platforms = ['sensor', 'binary_sensor', 'switch', 'button', 'select', 'number'];
  const found = [];
  for (const platform of platforms) {
    const file = path.join(compDir, `${platform}.py`);
    const txt = readTextSafe(file);
    if (!txt) continue;
    const keyMatches = [...txt.matchAll(/key\s*=\s*["']([a-zA-Z0-9_-]+)["']/g)];
    if (keyMatches.length > 0) {
      for (const m of keyMatches.slice(0, 6)) {
        found.push({ platform, key: slugify(m[1]), name: titleCase(m[1]) });
      }
    } else {
      found.push({ platform, key: `${platform}_primary`, name: `${titleCase(platform)} Status` });
    }
  }
  return found;
}

function sampleStateFor(platform, key, name) {
  const lower = `${key} ${name}`.toLowerCase();
  if (platform === 'binary_sensor') {
    const isProblem = /error|problem|warn|alert|stuck|offline|fail|low/.test(lower);
    return {
      state: isProblem ? 'off' : 'on',
      attributes: { friendly_name: name, device_class: isProblem ? 'problem' : 'connectivity' },
    };
  }
  if (platform === 'switch') {
    return { state: 'on', attributes: { friendly_name: name } };
  }
  if (platform === 'button') {
    return { state: '2026-12-21T09:30:00+00:00', attributes: { friendly_name: name } };
  }
  if (platform === 'select') {
    return { state: 'Auto', attributes: { friendly_name: name, options: ['Auto', 'Balanced', 'Eco', 'Manual'] } };
  }
  if (platform === 'number') {
    return { state: '30', attributes: { friendly_name: name, min: 0, max: 100, step: 1 } };
  }
  if (/percent|occupancy|auslastung|cpu|ram|battery|akku|fill|progress/.test(lower)) {
    return { state: '42', attributes: { friendly_name: name, unit_of_measurement: '%' } };
  }
  if (/temp/.test(lower)) {
    return { state: '21.5', attributes: { friendly_name: name, unit_of_measurement: '°C' } };
  }
  if (/power|watt|leistung/.test(lower)) {
    return { state: '185', attributes: { friendly_name: name, unit_of_measurement: 'W' } };
  }
  if (/price|preis|balance|euro|cost|budget/.test(lower)) {
    return { state: '19.99', attributes: { friendly_name: name, unit_of_measurement: '€' } };
  }
  if (/count|anzahl|total|items|deals|offers|clients|devices|queries/.test(lower)) {
    return { state: '14', attributes: { friendly_name: name } };
  }
  if (/status|state|mode/.test(lower)) {
    return { state: 'Connected', attributes: { friendly_name: name } };
  }
  return { state: 'Active', attributes: { friendly_name: name } };
}

/**
 * Synthesize a complete demo-data.json fixture for a Home Assistant integration repo,
 * optionally merging an existing partial fixture on top.
 */
export function synthesizeHaDemoFixture(sourceDir, existingFixture = null) {
  const ccDir = path.join(sourceDir, 'custom_components');
  let domain = existingFixture?.domain || '';
  let compDir = '';
  if (fs.existsSync(ccDir) && fs.statSync(ccDir).isDirectory()) {
    for (const d of fs.readdirSync(ccDir, { withFileTypes: true })) {
      if (d.isDirectory() && fs.existsSync(path.join(ccDir, d.name, 'manifest.json'))) {
        domain = domain || d.name;
        compDir = path.join(ccDir, d.name);
        break;
      }
    }
  }
  if (!domain) domain = slugify(path.basename(path.resolve(sourceDir)).replace(/^ha[-_]/, ''));

  const manifest = compDir ? readJsonSafe(path.join(compDir, 'manifest.json')) || {} : {};
  const stringsJson =
    (compDir && readJsonSafe(path.join(compDir, 'strings.json'))) ||
    (compDir && readJsonSafe(path.join(compDir, 'translations', 'en.json'))) ||
    {};
  const panelMeta = compDir ? parsePanelMeta(compDir, domain) : { domain, element: `${domain}-panel`, entry: `${domain}-panel.js`, title: titleCase(domain), staticDir: '' };
  const integrationName = existingFixture?.integration_name || manifest.name || panelMeta.title || titleCase(domain);
  const entryId = `${domain}_demo_entry`;
  const deviceId = `${domain}_demo_device`;

  const discovered = extractEntityKeysFromStrings(stringsJson);
  const fallback = discovered.length > 0 ? discovered : (compDir ? extractKeysFromPlatformPy(compDir) : []);
  const rawList = fallback.length > 0
    ? fallback.slice(0, 12)
    : [
        { platform: 'sensor', key: 'status', name: `${integrationName} Status` },
        { platform: 'sensor', key: 'active_items', name: 'Active Items' },
        { platform: 'binary_sensor', key: 'connected', name: 'Connection' },
        { platform: 'switch', key: 'auto_sync', name: 'Auto Sync' },
        { platform: 'button', key: 'refresh', name: 'Refresh Now' },
      ];

  const seen = new Set();
  const entities = [];
  const states = {};
  const nowIso = '2026-12-21T10:00:00+00:00';

  for (const item of rawList) {
    const eid = `${item.platform}.${domain}_${item.key}`;
    if (seen.has(eid)) continue;
    seen.add(eid);
    entities.push({
      entity_id: eid,
      platform: domain,
      device_id: deviceId,
      config_entry_id: entryId,
      name: item.name,
      original_name: item.name,
      disabled_by: null,
    });
    const sample = sampleStateFor(item.platform, item.key, item.name);
    states[eid] = {
      entity_id: eid,
      state: sample.state,
      attributes: sample.attributes,
      last_changed: nowIso,
      last_updated: nowIso,
    };
  }

  const alertOverrides = {};
  const firstSensor = entities.find((e) => e.entity_id.startsWith('sensor.'));
  const firstBinary = entities.find((e) => e.entity_id.startsWith('binary_sensor.'));
  if (firstSensor) {
    alertOverrides[firstSensor.entity_id] = {
      state: states[firstSensor.entity_id]?.attributes?.unit_of_measurement === '%' ? '94' : 'Degraded',
      attributes: { ...(states[firstSensor.entity_id]?.attributes || {}), warning: 'High load simulated' },
    };
  }
  if (firstBinary) {
    alertOverrides[firstBinary.entity_id] = {
      state: states[firstBinary.entity_id]?.state === 'on' ? 'off' : 'on',
    };
  }

  const synthesized = {
    schema_version: 1,
    domain,
    integration_name: integrationName,
    description: manifest.documentation || `Interactive demo preview for ${integrationName}`,
    panel: {
      element: panelMeta.element,
      entry: panelMeta.entry,
      title: panelMeta.title,
    },
    config_entries: [
      {
        entry_id: entryId,
        domain,
        title: `${integrationName} (Demo)`,
        state: 'loaded',
        supports_options: true,
      },
    ],
    devices: [
      {
        id: deviceId,
        name: `${integrationName} Hub`,
        manufacturer: 'FaserF',
        model: integrationName,
        sw_version: manifest.version || '1.0.0',
        identifiers: [[domain, 'demo']],
      },
    ],
    entities,
    states,
    options_flow: buildOptionsFlowFromStrings(stringsJson, domain),
    translations: flattenOptionsTranslations(stringsJson, domain),
    ws_responses: {},
    scenarios: {
      default: { label: 'Normal Operation', description: 'Healthy baseline demo states', states: {} },
      attention: { label: 'High Load / Warning', description: 'Simulated warning state for testing UI alerts', states: alertOverrides },
    },
  };

  if (!existingFixture || typeof existingFixture !== 'object') {
    return synthesized;
  }

  return {
    ...synthesized,
    ...existingFixture,
    panel: { ...synthesized.panel, ...(existingFixture.panel || {}) },
    config_entries: existingFixture.config_entries?.length ? existingFixture.config_entries : synthesized.config_entries,
    devices: existingFixture.devices?.length ? existingFixture.devices : synthesized.devices,
    entities: existingFixture.entities?.length ? existingFixture.entities : synthesized.entities,
    states: existingFixture.states && Object.keys(existingFixture.states).length ? existingFixture.states : synthesized.states,
    options_flow: existingFixture.options_flow !== undefined ? existingFixture.options_flow : synthesized.options_flow,
    translations: { ...synthesized.translations, ...(existingFixture.translations || {}) },
    ws_responses: { ...synthesized.ws_responses, ...(existingFixture.ws_responses || {}) },
    scenarios: { ...synthesized.scenarios, ...(existingFixture.scenarios || {}) },
  };
}
