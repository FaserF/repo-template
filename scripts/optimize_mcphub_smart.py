#!/usr/bin/env python3
"""Generalized MCPHub ``$smart`` Routing Optimizer.

Merges the canonical ``smarthome-launcher`` catalog from ``faserf_ha_templates`` with an
optional site-local catalog module or JSON file, updates PostgreSQL + ``mcp_settings.json``,
prunes stale vectors for disabled/deleted servers, and re-embeds all enabled servers and
tools with E5 asymmetric ``"passage: "`` prefixes. Zero hardcoded private hostnames or paths.
"""

from __future__ import annotations

import argparse
import base64
import importlib.util
import json
import os
import pathlib
import shutil
import subprocess
import sys
import time
import urllib.request

__version__ = "12.6.10"

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
HA_TMPL_SRC = REPO_ROOT / "packages" / "faserf-ha-templates" / "src"
if HA_TMPL_SRC.is_dir() and str(HA_TMPL_SRC) not in sys.path:
    sys.path.insert(0, str(HA_TMPL_SRC))

try:
    from faserf_ha_templates.launcher_smart_catalog import (  # type: ignore[import-not-found]
        SMARTHOME_LAUNCHER_SERVER_META,
        SMARTHOME_LAUNCHER_SERVER_NAME,
        SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS,
    )
except ImportError:
    SMARTHOME_LAUNCHER_SERVER_NAME = "smarthome-launcher"
    SMARTHOME_LAUNCHER_SERVER_META = (
        "SmartHome Launcher (HA): ADB, Android TV, Phone & Virtual Android control.",
        ["adb", "android", "launcher", "tv", "phone"],
    )
    SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS = {}


def sql_str(value: str) -> str:
    return "'" + value.replace("'", "''") + "'"


def vec_literal(vec: list[float]) -> str:
    return "'[" + ",".join(f"{x:.7f}" for x in vec) + "]'::vector"


def load_catalog(
    catalog_path: pathlib.Path | None,
) -> tuple[dict[str, tuple[str, list[str]]], dict[str, tuple[str, str]], dict[str, tuple[str, list[str]]]]:
    """Load optional local catalog (.py or .json) and merge canonical launcher metadata."""
    server_meta: dict[str, tuple[str, list[str]]] = {}
    tool_enrichments: dict[str, tuple[str, str]] = {}
    group_defs: dict[str, tuple[str, list[str]]] = {}

    if catalog_path and catalog_path.is_file():
        if catalog_path.suffix == ".json":
            raw = json.loads(catalog_path.read_text(encoding="utf-8"))
            for k, v in (raw.get("SERVER_META") or {}).items():
                server_meta[k] = (str(v[0]), list(v[1]))
            for k, v in (raw.get("TOOL_ENRICHMENTS") or {}).items():
                tool_enrichments[k] = (str(v[0]), str(v[1]))
            for k, v in (raw.get("GROUP_DEFS") or {}).items():
                group_defs[k] = (str(v[0]), list(v[1]))
        else:
            spec = importlib.util.spec_from_file_location("local_mcphub_catalog", catalog_path)
            if spec and spec.loader:
                mod = importlib.util.module_from_spec(spec)
                spec.loader.exec_module(mod)
                server_meta.update(getattr(mod, "SERVER_META", {}))
                tool_enrichments.update(getattr(mod, "TOOL_ENRICHMENTS", {}))
                group_defs.update(getattr(mod, "GROUP_DEFS", {}))

    server_meta.setdefault(SMARTHOME_LAUNCHER_SERVER_NAME, SMARTHOME_LAUNCHER_SERVER_META)
    for key, val in SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS.items():
        tool_enrichments.setdefault(key, val)
    return server_meta, tool_enrichments, group_defs


def resolve_onnx_url(explicit_url: str = "", onnx_container: str = "onnx-embeddings") -> str:
    env_url = explicit_url.strip() or os.environ.get("MCPHUB_ONNX_URL", "").strip()
    if env_url:
        return env_url.rstrip("/") if env_url.endswith("/v1/embeddings") else env_url.rstrip("/") + "/v1/embeddings"
    candidates = [f"http://{onnx_container}:8088", "http://127.0.0.1:8088"]
    try:
        ip = subprocess.check_output(
            ["docker", "inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", onnx_container],
            text=True,
        ).strip()
        if ip:
            candidates.append(f"http://{ip}:8088")
    except (subprocess.SubprocessError, OSError) as exc:
        print(f"Note: docker inspect skipped for {onnx_container}: {exc}", file=sys.stderr)
    for base in candidates:
        try:
            with urllib.request.urlopen(f"{base}/health", timeout=3) as r:
                if r.status == 200:
                    return f"{base}/v1/embeddings"
        except (urllib.error.URLError, TimeoutError, OSError):
            continue
    raise RuntimeError(f"Could not reach ONNX embeddings service at any of: {candidates}")


class _Optimizer:
    def __init__(
        self,
        *,
        mcphub_dir: pathlib.Path,
        pg_container: str,
        pg_user: str,
        pg_db: str,
        onnx_url: str,
        server_meta: dict[str, tuple[str, list[str]]],
        tool_enrichments: dict[str, tuple[str, str]],
        group_defs: dict[str, tuple[str, list[str]]],
    ) -> None:
        self.mcphub_dir = mcphub_dir
        self.settings_path = mcphub_dir / "mcp_settings.json"
        self.pg_container = pg_container
        self.pg_user = pg_user
        self.pg_db = pg_db
        self.onnx_url = onnx_url
        self.server_meta = server_meta
        self.tool_enrichments = tool_enrichments
        self.group_defs = group_defs

    def psql(self, sql: str) -> str:
        proc = subprocess.run(
            [
                "docker",
                "exec",
                "-i",
                self.pg_container,
                "psql",
                "-U",
                self.pg_user,
                "-d",
                self.pg_db,
                "-v",
                "ON_ERROR_STOP=1",
                "-t",
                "-A",
            ],
            input=sql,
            text=True,
            capture_output=True,
            check=True,
        )
        return proc.stdout

    def embed_passages(self, texts: list[str]) -> list[list[float]]:
        prefixed = [t if t.lower().startswith("passage: ") else f"passage: {t}" for t in texts]
        body = json.dumps({"model": "local-onnx-int8", "input": prefixed, "input_type": "passage"}).encode("utf-8")
        req = urllib.request.Request(self.onnx_url, data=body, headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=120) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        items = sorted(data["data"], key=lambda x: x["index"])
        return [it["embedding"] for it in items]

    def update_smart_routing_config(self) -> None:
        cur_raw = self.psql('SELECT "smartRouting" FROM system_config WHERE id = \'default\';').strip()
        sr = json.loads(cur_raw) if cur_raw else {}
        sr["serverDescriptionMode"] = "full"
        sr["progressiveDisclosure"] = False
        sr["fullSchemaTopN"] = 3
        sr["similarityThreshold"] = 0.25
        sr["toolDefinitionFields"] = ["title", "annotations"]
        sr["embeddingDocumentPrefix"] = "passage: "
        sr["embeddingQueryPrefix"] = "query: "
        self.psql(
            f'UPDATE system_config SET "smartRouting" = {sql_str(json.dumps(sr, ensure_ascii=False))}, '
            "updated_at = NOW() WHERE id = 'default';"
        )

    def sync_servers_and_settings(self, enabled_servers: list[str]) -> tuple[int, int]:
        updated_db = 0
        for name in enabled_servers:
            if name not in self.server_meta:
                continue
            desc, tags = self.server_meta[name]
            self.psql(
                f"UPDATE servers SET description = {sql_str(desc)}, "
                f"tags = {sql_str(json.dumps(tags, ensure_ascii=False))}, "
                f"updated_at = NOW() WHERE name = {sql_str(name)};"
            )
            updated_db += 1

        raw_cfg = json.loads(self.settings_path.read_text(encoding="utf-8"))
        srvs_json = raw_cfg.get("mcpServers") or {}
        for name, (desc, tags) in self.server_meta.items():
            if name in srvs_json and isinstance(srvs_json[name], dict):
                srvs_json[name]["description"] = desc
                srvs_json[name]["tags"] = tags

        by_srv: dict[str, dict[str, str]] = {}
        for cid, (ai_desc, _embed) in self.tool_enrichments.items():
            srv_name, rname = cid.split(":", 1)
            by_srv.setdefault(srv_name, {})[rname] = ai_desc

        overrides_written = 0
        for srv_name, overrides in by_srv.items():
            if srv_name in srvs_json and isinstance(srvs_json[srv_name], dict):
                tmap = srvs_json[srv_name].setdefault("tools", {})
                if not isinstance(tmap, dict):
                    tmap = {}
                    srvs_json[srv_name]["tools"] = tmap
                for rname, ai_desc in overrides.items():
                    entry = tmap.get(rname) if isinstance(tmap.get(rname), dict) else {}
                    entry["enabled"] = bool(entry.get("enabled", True))
                    entry["description"] = ai_desc
                    tmap[rname] = entry
                    overrides_written += 1

        for s_cfg in srvs_json.values():
            if isinstance(s_cfg, dict) and isinstance(s_cfg.get("tools"), dict):
                for tname, tcfg in list(s_cfg["tools"].items()):
                    if not isinstance(tcfg, dict):
                        s_cfg["tools"][tname] = {"enabled": True}
                    elif not isinstance(tcfg.get("enabled"), bool):
                        tcfg["enabled"] = True

        self.settings_path.write_text(json.dumps(raw_cfg, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

        for srv_name, overrides in by_srv.items():
            if srv_name not in enabled_servers:
                continue
            cur_tools_raw = self.psql(
                f"SELECT coalesce(tools::text, '{{}}') FROM servers WHERE name = {sql_str(srv_name)};"
            ).strip()
            try:
                tmap = json.loads(cur_tools_raw) if cur_tools_raw else {}
            except ValueError:
                tmap = {}
            if not isinstance(tmap, dict):
                tmap = {}
            for rname, ai_desc in overrides.items():
                entry = tmap.get(rname) if isinstance(tmap.get(rname), dict) else {}
                entry["enabled"] = bool(entry.get("enabled", True))
                entry["description"] = ai_desc
                tmap[rname] = entry
            self.psql(
                f"UPDATE servers SET tools = {sql_str(json.dumps(tmap, ensure_ascii=False))}, "
                f"updated_at = NOW() WHERE name = {sql_str(srv_name)};"
            )
        return updated_db, overrides_written

    def sync_groups(self, enabled_servers: list[str]) -> None:
        enabled_set = set(enabled_servers)
        for gname, (gdesc, srvs) in self.group_defs.items():
            valid = [s for s in srvs if s in enabled_set]
            payload = json.dumps(valid, ensure_ascii=False)
            existing = self.psql(f"SELECT count(*) FROM groups WHERE name = {sql_str(gname)};").strip()
            if existing == "0":
                self.psql(
                    "INSERT INTO groups (id, name, description, servers, created_at, updated_at) "
                    f"VALUES (gen_random_uuid(), {sql_str(gname)}, {sql_str(gdesc)}, {sql_str(payload)}, NOW(), NOW());"
                )
            else:
                self.psql(
                    f"UPDATE groups SET description = {sql_str(gdesc)}, servers = {sql_str(payload)}, "
                    f"updated_at = NOW() WHERE name = {sql_str(gname)};"
                )
        self.psql(
            f"UPDATE groups SET description = {sql_str(f'Full access to all {len(enabled_servers)} enabled MCPHub servers')}, "
            "updated_at = NOW() WHERE name = 'All';"
        )

    def reembed_all(self, enabled_servers: list[str]) -> None:
        disabled = self.psql("SELECT name FROM servers WHERE NOT enabled;").strip().splitlines()
        enabled_in = ",".join(sql_str(s) for s in enabled_servers)
        for dsrv in disabled:
            self.psql(f"DELETE FROM vector_embeddings WHERE content_type = 'server' AND content_id = {sql_str(dsrv)};")
        if enabled_servers:
            self.psql(
                f"DELETE FROM vector_embeddings WHERE content_type = 'tool' "
                f"AND split_part(content_id, ':', 1) NOT IN ({enabled_in});"
            )
            self.psql(
                f"DELETE FROM vector_embeddings WHERE content_type = 'server' "
                f"AND content_id NOT IN ({enabled_in});"
            )

        srv_items: list[tuple[str, str, str]] = []
        for name in enabled_servers:
            desc, tags = self.server_meta.get(name, ("", []))
            if not desc:
                continue
            text = f"{name}: {desc}"
            meta = json.dumps({"serverName": name, "description": desc, "tags": tags}, ensure_ascii=False)
            srv_items.append((name, text, meta))

        srv_vecs: list[list[float]] = []
        for i in range(0, len(srv_items), 16):
            srv_vecs.extend(self.embed_passages([t[1] for t in srv_items[i : i + 16]]))
        if srv_items:
            self.psql(
                "\n".join(
                    f"UPDATE vector_embeddings SET embedding = {vec_literal(vec)}, "
                    f"text_content = {sql_str(text)}, metadata = {sql_str(meta)}, updated_at = NOW() "
                    f"WHERE content_type = 'server' AND content_id = {sql_str(name)};"
                    for (name, text, meta), vec in zip(srv_items, srv_vecs, strict=True)
                )
            )

        if not enabled_servers:
            return
        rows_raw = self.psql(
            "SELECT content_id, replace(encode(convert_to(text_content,'UTF8'),'base64'), E'\\n', ''), "
            "replace(encode(convert_to(coalesce(metadata,''),'UTF8'),'base64'), E'\\n', '') "
            f"FROM vector_embeddings WHERE content_type = 'tool' AND split_part(content_id, ':', 1) IN ({enabled_in});"
        )
        updates: list[tuple[str, str, str, str]] = []
        enriched = 0
        for line in rows_raw.strip().splitlines():
            if "|" not in line:
                continue
            cid, tc_b64, md_b64 = line.split("|", 2)
            orig_text = base64.b64decode(tc_b64).decode("utf-8", "replace")
            orig_meta_raw = base64.b64decode(md_b64).decode("utf-8", "replace")
            srv_name, rname = cid.split(":", 1)
            clean_tool = rname.removeprefix(f"{srv_name}-").replace("_", " ").replace("-", " ")
            if cid in self.tool_enrichments:
                ai_desc, embed_phrase = self.tool_enrichments[cid]
                new_text = f"{srv_name} {clean_tool}: {embed_phrase}"
                try:
                    meta = json.loads(orig_meta_raw) if orig_meta_raw.strip() else {}
                    orig_desc = str(meta.get("description") or "").strip()
                    if " | " in orig_desc and orig_desc.startswith("["):
                        orig_desc = orig_desc.split(" | ", 1)[1].strip()
                    meta["description"] = (
                        f"{ai_desc} | {orig_desc}"
                        if orig_desc and not orig_desc.startswith(ai_desc)
                        else ai_desc
                    )
                    new_meta = json.dumps(meta, ensure_ascii=False)
                except ValueError:
                    new_meta = orig_meta_raw
                enriched += 1
            else:
                base = orig_text.split(" :: ", 1)[-1] if " :: " in orig_text else orig_text
                new_text = base.replace("additionalProperties ", "").strip()[:320]
                new_meta = orig_meta_raw
            updates.append((cid, new_text, new_meta, new_text[:320]))

        vecs: list[list[float]] = []
        for i in range(0, len(updates), 32):
            vecs.extend(self.embed_passages([u[3] for u in updates[i : i + 32]]))
        for i in range(0, len(updates), 200):
            sql = "\n".join(
                f"UPDATE vector_embeddings SET embedding = {vec_literal(vec)}, "
                f"text_content = {sql_str(nt)}, metadata = {sql_str(nm)}, updated_at = NOW() "
                f"WHERE content_type = 'tool' AND content_id = {sql_str(cid)};"
                for (cid, nt, nm, _), vec in zip(updates[i : i + 200], vecs[i : i + 200], strict=True)
            )
            self.psql(sql)
        print(f"Re-embedded {len(srv_items)} servers and {len(updates)} tools ({enriched} enriched).")


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Optimize MCPHub $smart routing and E5 embeddings.")
    parser.add_argument("--mcphub-dir", default=os.environ.get("MCPHUB_DIR", "./data/mcphub"))
    parser.add_argument("--catalog", default=os.environ.get("MCPHUB_CATALOG_PATH", ""))
    parser.add_argument("--pg-container", default=os.environ.get("MCPHUB_PG_CONTAINER", "mcphub-postgres"))
    parser.add_argument("--pg-user", default=os.environ.get("MCPHUB_PG_USER", "mcphub"))
    parser.add_argument("--pg-db", default=os.environ.get("MCPHUB_PG_DB", "mcphub"))
    parser.add_argument("--onnx-url", default=os.environ.get("MCPHUB_ONNX_URL", ""))
    parser.add_argument("--onnx-container", default=os.environ.get("MCPHUB_ONNX_CONTAINER", "onnx-embeddings"))
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    mcphub_dir = pathlib.Path(args.mcphub_dir).resolve()
    catalog_path = pathlib.Path(args.catalog).resolve() if args.catalog else None
    if catalog_path is None:
        default_cat = pathlib.Path(__file__).resolve().parent / "mcphub_smart_catalog.py"
        if default_cat.is_file():
            catalog_path = default_cat

    server_meta, tool_enrichments, group_defs = load_catalog(catalog_path)
    onnx_url = resolve_onnx_url(args.onnx_url, args.onnx_container)
    settings_path = mcphub_dir / "mcp_settings.json"
    if not settings_path.is_file():
        raise FileNotFoundError(f"mcp_settings.json not found at {settings_path}")

    bak_json = settings_path.with_name(f"mcp_settings.json.bak-smartopt-{int(time.time())}")
    shutil.copy2(settings_path, bak_json)
    for old in sorted(mcphub_dir.glob("mcp_settings.json.bak-smartopt-*"))[:-3]:
        old.unlink(missing_ok=True)

    opt = _Optimizer(
        mcphub_dir=mcphub_dir,
        pg_container=args.pg_container,
        pg_user=args.pg_user,
        pg_db=args.pg_db,
        onnx_url=onnx_url,
        server_meta=server_meta,
        tool_enrichments=tool_enrichments,
        group_defs=group_defs,
    )
    opt.update_smart_routing_config()
    enabled = opt.psql("SELECT name FROM servers WHERE enabled = true ORDER BY name;").strip().splitlines()
    db_srv, json_ovr = opt.sync_servers_and_settings(enabled)
    print(f"Synced {db_srv}/{len(enabled)} servers and {json_ovr} tool overrides.")
    opt.sync_groups(enabled)
    opt.reembed_all(enabled)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
