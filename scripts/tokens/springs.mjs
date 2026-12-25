/**
 * Analytical damped harmonic oscillator solver emitting CSS linear(...) spring curves.
 * Single source of truth for Web CSS springs and @faserf/ui-core generated motion specs.
 */

export function kebabCase(str) {
  return String(str)
    .replace(/([a-z0-9])([A-Z])/g, "$1-$2")
    .replace(/[_\s]+/g, "-")
    .toLowerCase();
}

/**
 * Evaluates unit-step progress y(t) for a damped harmonic oscillator with
 * y(0) = 0, y'(0) = 0, y(inf) = 1.
 */
export function evaluateSpring(t, stiffness, dampingRatio, mass = 1) {
  const omega0 = Math.sqrt(stiffness / mass);
  const zeta = dampingRatio;
  if (t <= 0) return 0;

  if (zeta < 1 - 1e-6) {
    const omegad = omega0 * Math.sqrt(1 - zeta * zeta);
    const decay = Math.exp(-zeta * omega0 * t);
    return 1 - decay * (Math.cos(omegad * t) + ((zeta * omega0) / omegad) * Math.sin(omegad * t));
  }
  if (Math.abs(zeta - 1) <= 1e-6) {
    const decay = Math.exp(-omega0 * t);
    return 1 - decay * (1 + omega0 * t);
  }
  const sq = Math.sqrt(zeta * zeta - 1);
  const r1 = -omega0 * (zeta - sq);
  const r2 = -omega0 * (zeta + sq);
  return 1 - (r2 * Math.exp(r1 * t) - r1 * Math.exp(r2 * t)) / (r2 - r1);
}

export function dampingFromRatio(dampingRatio, stiffness, mass = 1) {
  return Number((2 * dampingRatio * Math.sqrt(stiffness * mass)).toFixed(2));
}

function findSettleDurationSec(stiffness, dampingRatio, mass = 1) {
  const step = 0.002;
  const maxT = 4.0;
  const epsilon = 0.0015;
  const samples = [];
  for (let t = 0; t <= maxT; t += step) {
    samples.push([t, evaluateSpring(t, stiffness, dampingRatio, mass)]);
  }
  let settleIdx = samples.length - 1;
  for (let i = samples.length - 1; i >= 0; i--) {
    if (Math.abs(1 - samples[i][1]) > epsilon) {
      settleIdx = Math.min(samples.length - 1, i + 1);
      break;
    }
  }
  return Math.max(0.08, Number(samples[settleIdx][0].toFixed(3)));
}

function perpendicularDistance(pt, start, end) {
  const dx = end[0] - start[0];
  const dy = end[1] - start[1];
  const lenSq = dx * dx + dy * dy;
  if (lenSq === 0) return Math.hypot(pt[0] - start[0], pt[1] - start[1]);
  const t = ((pt[0] - start[0]) * dx + (pt[1] - start[1]) * dy) / lenSq;
  const projX = start[0] + t * dx;
  const projY = start[1] + t * dy;
  return Math.hypot(pt[0] - projX, pt[1] - projY);
}

function rdpSimplify(points, tolerance) {
  if (points.length <= 2) return points;
  let maxDist = 0;
  let maxIdx = 0;
  const start = points[0];
  const end = points[points.length - 1];
  for (let i = 1; i < points.length - 1; i++) {
    const d = perpendicularDistance(points[i], start, end);
    if (d > maxDist) {
      maxDist = d;
      maxIdx = i;
    }
  }
  if (maxDist > tolerance) {
    const left = rdpSimplify(points.slice(0, maxIdx + 1), tolerance);
    const right = rdpSimplify(points.slice(maxIdx), tolerance);
    return [...left.slice(0, -1), ...right];
  }
  return [start, end];
}

function formatNum(n, decimals = 4) {
  const rounded = Number(n.toFixed(decimals));
  return Object.is(rounded, -0) ? "0" : String(rounded);
}

/**
 * Solves a spring spec to a compact CSS linear(...) curve and settle duration in ms.
 */
export function solveSpringCss({ stiffness, dampingRatio, mass = 1, maxPoints = 24 }) {
  const durationSec = findSettleDurationSec(stiffness, dampingRatio, mass);
  const sampleCount = 120;
  const raw = [];
  for (let i = 0; i <= sampleCount; i++) {
    const u = i / sampleCount;
    const t = u * durationSec;
    const y = i === 0 ? 0 : i === sampleCount ? 1 : evaluateSpring(t, stiffness, dampingRatio, mass);
    raw.push([u, y]);
  }

  let tolerance = 0.004;
  let simplified = rdpSimplify(raw, tolerance);
  while (simplified.length > maxPoints && tolerance < 0.05) {
    tolerance *= 1.35;
    simplified = rdpSimplify(raw, tolerance);
  }

  const stops = simplified.map(([u, y], idx) => {
    if (idx === 0) return "0";
    if (idx === simplified.length - 1) return "1";
    const pct = formatNum(u * 100, 1);
    return `${formatNum(y, 4)} ${pct}%`;
  });

  return {
    linear: `linear(${stops.join(", ")})`,
    durationMs: Math.round(durationSec * 1000),
    stops: simplified.map(([u, y]) => ({
      progress: Number(u.toFixed(4)),
      value: Number(y.toFixed(4)),
    })),
  };
}

/**
 * Merges motion.spring and springs entries into a unified map of solved CSS spring curves.
 */
export function collectSolvedSprings(tokens) {
  const merged = {
    ...(tokens.motion?.spring || {}),
    ...(tokens.springs || {}),
  };
  const result = {};
  for (const [name, spec] of Object.entries(merged)) {
    const solved = solveSpringCss({
      stiffness: spec.stiffness,
      dampingRatio: spec.dampingRatio,
      mass: spec.mass ?? 1,
    });
    result[name] = {
      ...spec,
      cssName: kebabCase(name),
      damping: dampingFromRatio(spec.dampingRatio, spec.stiffness, spec.mass ?? 1),
      mass: spec.mass ?? 1,
      ...solved,
    };
  }
  return result;
}

export function formatSpringCssVars(tokens, indent = "    ") {
  const solved = collectSolvedSprings(tokens);
  const lines = [];
  for (const entry of Object.values(solved)) {
    lines.push(`${indent}--faserf-spring-${entry.cssName}: ${entry.linear};`);
    lines.push(`${indent}--faserf-spring-${entry.cssName}-duration: ${entry.durationMs}ms;`);
  }
  return lines;
}
