---
name: benchmark
description: Methodological performance audit ("Explain the Number") before trusting or reporting latency, throughput, memory, or speedup claims.
---

# `/benchmark` — Methodological Performance Audit ("Explain the Number")

Never trust or publish a speedup, latency, throughput, or memory claim without passing this checklist.

## Required Checks

1. **Baseline Parity:** Compare identical inputs, build modes (release vs debug), warm-up iterations, and hardware/container limits.
2. **Variance & Percentiles:** Report `n` iterations, `p50`, `p95`, `p99`, and spread — never a single cherry-picked run.
3. **Bottleneck Attribution:** Explain *why* the number changed (allocations, syscalls, I/O round-trips, lock contention, algorithmic complexity).
4. **Dead-Code & Cache Traps:** Verify the compiler/JIT did not optimize away the work and distinguish cold vs warm caches explicitly.
5. **Reproducible Command:** Include the exact benchmark command, environment info, and raw summary output.
