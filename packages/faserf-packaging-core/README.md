# faserf-packaging-core

Pure-Python 3.12+ (3.14-tested) packaging core library providing cross-platform:

- **Analyzers**: EXE/PE (with pure-Python PE fallback & 23+ installer engines), pure-Python OLE2/CFB MSI reader (no `msilib`), MSIX/AppX manifest parser, macOS `.pkg`/`.dmg`/`.app`/`.ipa` analyzer (with pure-Python `xar` XML TOC parser), and nested archive inspector.
- **Packers**: Pure-Python `.intunewin` builder and round-trip verifier/decryptor (AES-256-CBC + HMAC-SHA256 + `Detection.xml`).
- **Clients**: Injectable-session Microsoft Graph Intune/Entra ID client, Exchange Online mail-flow client, and Winget REST/GitHub client.
- **Generators**: Multi-file Winget YAML manifests, PowerShell Intune install/uninstall/detection scripts, PSADT v4 `Invoke-AppDeployToolkit.ps1`, macOS `install.sh` / `.mobileconfig`, and Windows Sandbox `.wsb` configs.
- **Security**: Streaming SHA-256/SHA-1/MD5 hashing, OSV.dev batch vulnerability queries, and optional VirusTotal v3 hash lookup.

## Testing

```bash
uv run --no-project --python 3.14 \
  --with pytest --with pefile --with olefile --with py7zr \
  --with cryptography --with requests --with pyyaml \
  pytest tests/ -q
```
