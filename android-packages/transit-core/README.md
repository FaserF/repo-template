# `transit-core`

Pure-JVM Kotlin library providing unified public-transit data access, consolidation, and deep-linking across FaserF Android, TV, and Desktop apps.

## Features

- **Strict self-hosted configuration** (`TransitNotConfiguredException`) — zero silent fallbacks to public transit servers.
- **`DbfTransitClient`**:
  - Live IRIS departure boards with automatic ambiguous-station candidate resolution (`MZO`, etc.).
  - Regional EFA/HAFAS data source support (e.g. `efa=MVV`, `hafas=BVG`).
  - GPS nearby station discovery via `POST /_geolocation` (km → m conversion + DS100/EVA deduplication).
- **`BahnvorhersageClient`**:
  - Cached station directory (`/api/station_list.json`).
  - Multi-leg A→B journey planning (`POST /api/journeys`) with ML transfer reliability scores (`transferScore`) and delay probability distributions (`departureDelayPrediction` / `arrivalDelayPrediction`).
- **`UnifiedTransitRepository`**:
  - Consolidates DBF live boards/platforms/cancellations onto Bahn-Vorhersage leg 1 automatically with zero manual provider selection.
- **`TransitMapsDeepLink`**:
  - Builds Google Maps transit-mode (`3e3`) deep-links with exact depart-at (`6e0`) or arrive-by (`6e1`) timestamps, plus walking directions to nearby stations.

## Credits & Acknowledgments

- **DBF / DB-Infoscreen** by **Daniel Friesel (derf)** — [finalrewind.org/projects/db-fakedisplay](https://finalrewind.org/projects/db-fakedisplay/) · [dbf.finalrewind.org](https://dbf.finalrewind.org)
- **Bahn-Vorhersage** — [bahnvorhersage.de](https://bahnvorhersage.de) · [gitlab.com/bahnvorhersage](https://gitlab.com/bahnvorhersage)
- **ha-db_infoscreen** Home Assistant integration patterns — [faserf.github.io/ha-db_infoscreen](https://faserf.github.io/ha-db_infoscreen/)
