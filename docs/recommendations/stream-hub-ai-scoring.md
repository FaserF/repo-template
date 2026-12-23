# Stream Hub AI — Hybrid Jellyfin Recommendation Scoring Contract

Canonical, reusable specification shared across `@FaserF` media apps (Stream Hub AI, Smart Home Launcher, TV Channels).

## 1. Blend Ratio

- **40% Fresh Arrivals (`isNew = true`)**: Pulled from `/Users/{userId}/Items/Latest` across all libraries.
- **60% Taste-Matched Back-Catalog (`isNew = false`)**: Pulled from `/Users/{userId}/Items?Filters=IsUnplayed&Recursive=true&IncludeItemTypes=Movie,Series`.

## 2. Affinity & Quality Score

Each candidate item receives a normalized score in `[0.0, 1.0]`:

```text
score = 0.55 * genreAffinity + 0.25 * (imdbRating / 10.0) + 0.20 * (rottenTomatoes / 100.0)
```

- `genreAffinity`: Frequency of the item's strongest matching genre in the user's watched history divided by the user's top genre frequency.
- Missing Rotten Tomatoes falls back to normalized IMDb/Community rating (`0.5` neutral default).

## 3. Diversity & Deduplication

- Deduplicate strictly by Jellyfin `Id` across `Latest` and `Catalog`.
- Cap any single primary genre to **at most 4 items** inside a 16-item recommendation rail when enough candidates exist.
- Attach a concise human-readable `reasonTag` (`NEW`, `BECAUSE <GENRE>`, or `FOR YOU`).

## 4. Client Deep-Link Dispatch

- Default client package: `org.jellyfin.androidtv` (TV) / `org.jellyfin.mobile` (Phone).
- Configurable override: `jellyfin_client_package` (e.g., `com.edde746.plezy` for Plezy).
- Native Android TV Preview Channel ID: `faserf_jellyfin_recs` (`"For You · Jellyfin"`), placed directly beneath `Continue watching`.
