#!/usr/bin/env python3
"""Shell & API purity guardrail v2 for qq-xposed-workbench.

Covers all 6 audit dimensions:
1. All locale strings.xml files (shell/res/values*/strings.xml), not just values/.
2. Full api/ directory tracking (file inventory + SHA-256 + token scan).
3. Layout XML content scanning (plugin tokens + hardcoded android:text/hint/contentDescription).
4. Other res/ dirs (drawable*, raw*, xml*, values*) and AndroidManifest.xml (activities, permissions, usesCleartextTraffic, tokens).
5. Non-.java files (.kt, .kts, .gradle, .xml, .json, .pro, assets/*).
6. Structural gate: tracks exact inventory of shell/src/**, layout/**, drawable/**, api/**,
   and Manifest components — any NEW file/Activity/permission fails --check-new even with zero plugin tokens.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SHELL_DIR = ROOT / "shell"
API_DIR = ROOT / "api"
PLUGINS_DIR = ROOT / "plugins"
BASELINE_FILE = ROOT / "tools" / "shell_purity_baseline.json"

CODE_EXTS = {".java", ".kt", ".kts", ".gradle", ".xml", ".json", ".pro", ".txt"}

EXTRA_TOKENS = [
    ("qzone", "qzone-dump"),
    ("anon_", "anonymous-qa"),
    ("anonymous_qa", "anonymous-qa"),
    ("anonymous_accounts", "anonymous-qa"),
    ("SignStore", "signature-history"),
    ("SignHistory", "signature-history"),
    ("SignatureAccounts", "signature-history"),
    ("signature_history", "signature-history"),
    ("sign_title", "signature-history"),
    ("sign_count", "signature-history"),
    ("sign_sort_", "signature-history"),
    ("sign_likes_", "signature-history"),
    ("sign_comment_", "signature-history"),
    ("accounts_hint_uin", "signature-history"),
    ("accounts_query", "signature-history"),
    ("accounts_saved", "signature-history"),
    ("accounts_empty", "signature-history"),
    ("accounts_self", "signature-history"),
    ("accounts_count", "signature-history"),
    ("accounts_no_data", "signature-history"),
    ("accounts_bad_uin", "signature-history"),
    ("accounts_submitted", "signature-history"),
    ("accounts_remove_", "signature-history"),
    ("accounts_inactive_tip", "signature-history"),
    ("m.qpic.cn", "qzone-dump"),
    ("qlogo.cn", "qzone-dump"),
    ("moodTotal", "qzone-dump"),
    ("extraItems", "qzone-dump"),
    ("emotion_cgi", "qzone-dump"),
    ("get_msgb", "qzone-dump"),
    ("QzoneExport", "qzone-dump"),
    ("QzoneVisitors", "qzone-dump"),
    ("ic_stat_", "qzone-dump"),
]

HARDCODED_ATTR_RE = re.compile(
    r'android:(text|hint|contentDescription)\s*=\s*"([^"]+)"'
)
PLUGIN_KEY_PREFIXES = ("qzone_", "anon_", "sign_", "accounts_")


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def discover_plugin_ids() -> list[str]:
    if not PLUGINS_DIR.is_dir():
        return []
    return sorted(
        p.name for p in PLUGINS_DIR.iterdir()
        if p.is_dir() and not p.name.startswith(".")
    )


def build_patterns() -> list[tuple[str, re.Pattern[str], str]]:
    pats: list[tuple[str, re.Pattern[str], str]] = []
    seen: set[str] = set()
    for pid in discover_plugin_ids():
        for variant in (pid, pid.replace("-", "_")):
            if len(variant) >= 4 and variant.lower() not in seen:
                seen.add(variant.lower())
                pats.append((variant, re.compile(re.escape(variant), re.IGNORECASE), pid))
    for tok, owner in EXTRA_TOKENS:
        if tok.lower() not in seen:
            seen.add(tok.lower())
            pats.append((tok, re.compile(re.escape(tok), re.IGNORECASE), owner))
    return pats


def find_tokens(text: str, patterns: list[tuple[str, re.Pattern[str], str]]) -> dict[str, int]:
    hits: dict[str, int] = {}
    for tok, rx, _owner in patterns:
        c = len(rx.findall(text))
        if c:
            hits[tok] = c
    return hits


def is_hardcoded_ui_text(val: str) -> bool:
    v = val.strip()
    if not v or v.startswith("@") or v.startswith("?"):
        return False
    # Ignore pure punctuation, symbols, numbers, arrows
    if not re.search(r"[A-Za-z\u4e00-\u9fff]", v):
        return False
    return True


def scan() -> dict:
    patterns = build_patterns()
    violations: dict[str, dict] = {}
    inventory: dict[str, list[str]] = {
        "shell_src": [],
        "shell_layouts": [],
        "shell_drawables": [],
        "shell_assets": [],
        "api_files": [],
    }
    api_hashes: dict[str, str] = {}
    manifest_info: dict = {
        "activities": [],
        "receivers": [],
        "providers": [],
        "services": [],
        "permissions": [],
        "cleartext": False,
    }

    # 1. api/ full inventory + hash + token scan
    if API_DIR.is_dir():
        for f in sorted(p for p in API_DIR.rglob("*") if p.is_file()):
            rel = f.relative_to(ROOT).as_posix()
            inventory["api_files"].append(rel)
            api_hashes[rel] = sha256_file(f)
            if f.suffix.lower() in CODE_EXTS:
                txt = f.read_text(encoding="utf-8", errors="ignore")
                toks = find_tokens(txt, patterns)
                if toks:
                    violations[rel] = {"kind": "api_token", "tokens": toks}

    # 2. shell/src/** (Java, Kotlin, any non-java files)
    src_root = SHELL_DIR / "src"
    if src_root.is_dir():
        for f in sorted(p for p in src_root.rglob("*") if p.is_file()):
            rel = f.relative_to(ROOT).as_posix()
            inventory["shell_src"].append(rel)
            if f.suffix.lower() in CODE_EXTS:
                txt = f.read_text(encoding="utf-8", errors="ignore")
                toks = find_tokens(txt, patterns)
                if toks:
                    violations[rel] = {
                        "kind": f"src({f.suffix.lower().lstrip('.')})",
                        "lines": len(txt.splitlines()),
                        "tokens": toks,
                    }

    # 3. shell/assets/**
    assets_root = SHELL_DIR / "assets"
    if assets_root.is_dir():
        for f in sorted(p for p in assets_root.rglob("*") if p.is_file()):
            rel = f.relative_to(ROOT).as_posix()
            inventory["shell_assets"].append(rel)
            txt = f.read_text(encoding="utf-8", errors="ignore")
            toks = find_tokens(txt, patterns)
            if toks:
                violations[rel] = {"kind": "asset", "tokens": toks}

    # 4. shell/res/** (ALL locales, layouts content, drawables, raw, xml)
    res_root = SHELL_DIR / "res"
    if res_root.is_dir():
        for f in sorted(p for p in res_root.rglob("*") if p.is_file()):
            rel = f.relative_to(ROOT).as_posix()
            parent = f.parent.name
            if parent.startswith("layout"):
                inventory["shell_layouts"].append(rel)
            elif parent.startswith("drawable") or parent.startswith("mipmap"):
                inventory["shell_drawables"].append(rel)

            name_toks = find_tokens(f.name, patterns)
            if f.suffix.lower() in CODE_EXTS:
                txt = f.read_text(encoding="utf-8", errors="ignore")
            else:
                txt = ""

            if parent.startswith("values") and f.name == "strings.xml":
                keys = re.findall(r'name="([^"]+)"', txt)
                bad_keys = sorted(set(
                    k for k in keys
                    if k.startswith(PLUGIN_KEY_PREFIXES) or bool(find_tokens(k, patterns))
                ))
                if bad_keys:
                    violations[rel] = {
                        "kind": "strings",
                        "count": len(bad_keys),
                        "total_strings": len(keys),
                        "keys": bad_keys,
                    }
            elif parent.startswith("layout"):
                toks = find_tokens(txt, patterns)
                for k, v in name_toks.items():
                    toks[f"FILE:{k}"] = toks.get(f"FILE:{k}", 0) + v
                hardcoded = sorted(set(
                    f"{m.group(1)}={m.group(2)}"
                    for m in HARDCODED_ATTR_RE.finditer(txt)
                    if is_hardcoded_ui_text(m.group(2))
                ))
                if toks or hardcoded:
                    info: dict = {"kind": "layout"}
                    if toks:
                        info["tokens"] = toks
                    if hardcoded:
                        info["hardcoded_text"] = hardcoded
                    violations[rel] = info
            else:
                toks = find_tokens(txt, patterns) if txt else {}
                for k, v in name_toks.items():
                    toks[f"FILE:{k}"] = toks.get(f"FILE:{k}", 0) + v
                if toks:
                    violations[rel] = {"kind": f"res({parent})", "tokens": toks}

    # 5. shell/AndroidManifest.xml
    manifest = SHELL_DIR / "AndroidManifest.xml"
    if manifest.is_file():
        mtxt = manifest.read_text(encoding="utf-8", errors="ignore")
        rel = manifest.relative_to(ROOT).as_posix()
        manifest_info["activities"] = sorted(set(
            re.findall(r'<activity[^>]*android:name="([^"]+)"', mtxt)
        ))
        manifest_info["receivers"] = sorted(set(
            re.findall(r'<receiver[^>]*android:name="([^"]+)"', mtxt)
        ))
        manifest_info["providers"] = sorted(set(
            re.findall(r'<provider[^>]*android:name="([^"]+)"', mtxt)
        ))
        manifest_info["services"] = sorted(set(
            re.findall(r'<service[^>]*android:name="([^"]+)"', mtxt)
        ))
        manifest_info["permissions"] = sorted(set(
            re.findall(r'<uses-permission[^>]*android:name="([^"]+)"', mtxt)
        ))
        manifest_info["cleartext"] = bool(re.search(r'usesCleartextTraffic\s*=\s*"true"', mtxt))
        toks = find_tokens(mtxt, patterns)
        if toks:
            violations[rel] = {"kind": "manifest", "tokens": toks}

    return {
        "version": 2,
        "plugins": discover_plugin_ids(),
        "api_hashes": api_hashes,
        "manifest": manifest_info,
        "inventory": inventory,
        "violations": violations,
    }


def diff_baseline(current: dict, base: dict) -> list[str]:
    issues: list[str] = []

    # 1. api/ lock (no new, removed, or modified files without explicit baseline approval)
    cur_api = current.get("api_hashes", {})
    base_api = base.get("api_hashes", {})
    for f, h in sorted(cur_api.items()):
        if f not in base_api:
            issues.append(f"NEW FILE in api/: {f}")
        elif h != base_api[f]:
            issues.append(f"MODIFIED FILE in api/: {f}")
    for f in sorted(set(base_api) - set(cur_api)):
        issues.append(f"DELETED FILE in api/: {f}")

    # 2. Structural inventory lock (catches ExportHelper.java, new Activity, new layout/drawable)
    cur_inv = current.get("inventory", {})
    base_inv = base.get("inventory", {})
    for bucket in ("shell_src", "shell_layouts", "shell_drawables", "shell_assets"):
        added = sorted(set(cur_inv.get(bucket, [])) - set(base_inv.get(bucket, [])))
        for f in added:
            issues.append(f"NEW STRUCTURAL FILE [{bucket}]: {f}")

    # 3. AndroidManifest.xml structural lock
    cur_m = current.get("manifest", {})
    base_m = base.get("manifest", {})
    for field in ("activities", "receivers", "providers", "services", "permissions"):
        added = sorted(set(cur_m.get(field, [])) - set(base_m.get(field, [])))
        for item in added:
            issues.append(f"NEW MANIFEST {field.upper()[:-1]}: {item}")
    if cur_m.get("cleartext") and not base_m.get("cleartext"):
        issues.append("MANIFEST ENABLED usesCleartextTraffic=true")

    # 4. Token / strings / hardcoded layout text diff
    cur_v = current.get("violations", {})
    base_v = base.get("violations", {})
    for path, info in sorted(cur_v.items()):
        if path not in base_v:
            issues.append(f"NEW COUPLED FILE: {path} -> {info}")
            continue
        binfo = base_v[path]
        if info.get("kind") == "strings":
            added_keys = sorted(set(info.get("keys", [])) - set(binfo.get("keys", [])))
            if added_keys:
                issues.append(f"NEW PLUGIN STRINGS in {path}: {added_keys}")
        else:
            b_toks = binfo.get("tokens", {})
            for tok, cnt in sorted(info.get("tokens", {}).items()):
                if tok not in b_toks:
                    issues.append(f"NEW TOKEN in {path}: '{tok}' ({cnt}x)")
                elif cnt > b_toks[tok]:
                    issues.append(f"TOKEN GREW in {path}: '{tok}' {b_toks[tok]}x -> {cnt}x")
            added_hc = sorted(set(info.get("hardcoded_text", [])) - set(binfo.get("hardcoded_text", [])))
            if added_hc:
                issues.append(f"NEW HARDCODED LAYOUT TEXT in {path}: {added_hc}")

    return issues


def main() -> int:
    ap = argparse.ArgumentParser(description="Shell & API purity guardrail v2.")
    ap.add_argument("--save-baseline", action="store_true", help="Save current state to baseline JSON.")
    ap.add_argument("--check-new", action="store_true", help="Fail if any NEW coupling or structural addition appears.")
    ap.add_argument("--json", action="store_true", help="Output full JSON report.")
    args = ap.parse_args()

    report = scan()
    if args.save_baseline:
        BASELINE_FILE.parent.mkdir(parents=True, exist_ok=True)
        BASELINE_FILE.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(
            f"Baseline v2 saved: {len(report['violations'])} flagged files, "
            f"{len(report['api_hashes'])} api/ files locked, "
            f"{len(report['inventory']['shell_src'])} shell_src files locked."
        )
        return 0

    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
        return 0

    if args.check_new:
        if not BASELINE_FILE.is_file():
            print("ERROR: baseline file missing. Run with --save-baseline first.", file=sys.stderr)
            return 2
        base = json.loads(BASELINE_FILE.read_text(encoding="utf-8"))
        issues = diff_baseline(report, base)
        if issues:
            print(f"FAIL: {len(issues)} new shell/api purity violation(s) detected:")
            for issue in issues:
                print("  -", issue)
            return 1
        print("PASS: No new shell/api coupling or structural additions vs baseline v2.")
        return 0

    # Summary audit report
    strings_files = [p for p, i in report["violations"].items() if i["kind"] == "strings"]
    total_str_keys = sum(report["violations"][p]["count"] for p in strings_files)
    other_files = sorted(p for p, i in report["violations"].items() if i["kind"] != "strings")
    print(f"api/ locked files: {len(report['api_hashes'])}")
    print(f"shell/src files: {len(report['inventory']['shell_src'])} | layouts: {len(report['inventory']['shell_layouts'])} | drawables: {len(report['inventory']['shell_drawables'])}")
    print(f"Manifest activities: {len(report['manifest']['activities'])} | permissions: {report['manifest']['permissions']} | cleartext: {report['manifest']['cleartext']}")
    print(f"\nFlagged strings.xml files: {len(strings_files)} locales ({total_str_keys} total plugin-prefix keys)")
    for p in other_files:
        info = report["violations"][p]
        extra = ""
        if info.get("tokens"):
            top = ", ".join(f"{k}:{v}" for k, v in sorted(info["tokens"].items(), key=lambda kv: -kv[1])[:4])
            extra += f"tokens=[{top}]"
        if info.get("hardcoded_text"):
            extra += f" hardcoded={info['hardcoded_text']}"
        print(f"  [{info['kind']}] {p} -> {extra.strip()}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
