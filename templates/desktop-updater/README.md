# Cross-Platform Desktop Updater (`templates/desktop-updater`)

Reusable GitHub Releases update-manifest client matching `shared/ecosystem/update-manifest-spec.json`.

- Works for Windows `.exe` (Inno Setup / NSIS / MSI / portable), Android `.apk`, and companion release assets.
- Normalizes tags (strips leading `v`), verifies optional `SHA256SUMS.txt` checksums, streams download progress (0–100%), and returns platform silent-install arguments (`inno_silent`, `nsis`, `msiexec_quiet`).
- Zero hardcoded repos, URLs, or tokens — pass `repo`, `asset_pattern`, and `current_version` explicitly.
