import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { synthesizeHaDemoFixture } from '../../../scripts/synthesize-ha-fixture.mjs';
import { detectPreviewAdapter, ingestPreview } from '../../../scripts/ingest-preview.mjs';

test('synthesizeHaDemoFixture extracts domain, entities, options flow, and scenarios', () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'faserf-ha-synth-'));
  const comp = path.join(tmp, 'custom_components', 'demo_int');
  fs.mkdirSync(path.join(comp, 'frontend'), { recursive: true });
  fs.mkdirSync(path.join(comp, 'static', 'panel'), { recursive: true });
  fs.writeFileSync(path.join(comp, 'manifest.json'), JSON.stringify({ domain: 'demo_int', name: 'Demo Int', version: '2.1.0' }));
  fs.writeFileSync(path.join(comp, 'strings.json'), JSON.stringify({
    entity: {
      sensor: { occupancy: { name: 'Occupancy' } },
      switch: { alerts: { name: 'Alerts' } },
    },
    options: { step: { init: { data: { scan_interval: 'Scan Interval', enable_sync: 'Enable Sync' } } } },
  }));
  fs.writeFileSync(path.join(comp, 'frontend', 'panel.py'), 'DOMAIN = "demo_int"\nPANEL_ELEMENT = "demo-int-panel"\nPANEL_ENTRY = "demo-int-panel.js"\nPANEL_TITLE = "Demo Int"\n');
  fs.writeFileSync(path.join(comp, 'static', 'panel', 'demo-int-panel.js'), 'export const demo = true;\n');

  const fix = synthesizeHaDemoFixture(tmp);
  assert.equal(fix.domain, 'demo_int');
  assert.equal(fix.panel.element, 'demo-int-panel');
  assert.equal(fix.entities.length, 2);
  assert.equal(fix.states['sensor.demo_int_occupancy'].attributes.unit_of_measurement, '%');
  assert.equal(fix.options_flow.data_schema.length, 2);
  assert.ok(fix.scenarios.attention);

  const docsDest = path.join(tmp, 'out-docs');
  const pubDest = path.join(tmp, 'out-pub');
  fs.mkdirSync(docsDest, { recursive: true });
  fs.mkdirSync(pubDest, { recursive: true });

  const res = ingestPreview({
    sourceDir: tmp,
    docsDest,
    publicDest: pubDest,
    basePrefix: '/ha-demo',
    repoType: 'ha-integration',
    siteTitle: 'Demo Int',
  });
  assert.equal(res.enabled, true);
  assert.equal(res.adapter, 'ha-integration');
  assert.ok(fs.existsSync(path.join(docsDest, 'preview.mdx')));
  assert.ok(fs.existsSync(path.join(pubDest, 'preview', 'ha-host.html')));
  assert.ok(fs.existsSync(path.join(pubDest, 'preview', 'demo-data.json')));
  assert.ok(fs.existsSync(path.join(pubDest, 'preview', 'bundle', 'demo-int-panel.js')));
  fs.rmSync(tmp, { recursive: true, force: true });
});

test('detectPreviewAdapter returns none for non-UI repo', () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'faserf-noui-'));
  fs.writeFileSync(path.join(tmp, 'README.md'), '# CLI Only\n');
  assert.equal(detectPreviewAdapter(tmp, 'python', {}), 'none');
  fs.rmSync(tmp, { recursive: true, force: true });
});
