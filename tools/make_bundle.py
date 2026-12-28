#!/usr/bin/env python3
"""把 dist/ 里的插件 APK 打成「分组 + 插件」组合包（工作台一次导入）。

用法：python3 tools/make_bundle.py [版本号，如 v1.4.1]
产物：dist/qqxw-bundle-<版本>.zip
  内含 groups.json + <pluginId>.apk
  groups.json: {"qxwBundle":1,"groups":[{"name":..,"plugins":[id..]},..]}
  导入方式：工作台 → 右下角 + → 导入插件 → 选这个 zip。
"""
import json
import os
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DIST = os.path.join(ROOT, "dist")

GROUPS = [
    {"name": "消息", "plugins": ["anti-recall", "msg-display", "batch-recall", "tts-read"]},
    {"name": "QQ 数据", "plugins": ["signature-history", "qzone-dump", "anonymous-qa"]},
    {"name": "日常", "plugins": ["auto-signin"]},
]


def main():
    ver = sys.argv[1] if len(sys.argv) > 1 else "dev"
    ids = [p for g in GROUPS for p in g["plugins"]]
    out = os.path.join(DIST, "qqxw-bundle-%s.zip" % ver)
    if os.path.exists(out):
        os.remove(out)
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("groups.json", json.dumps(
            {"qxwBundle": 1, "groups": GROUPS}, ensure_ascii=False, indent=2))
        for i in ids:
            src = os.path.join(DIST, "%s-plugin.apk" % i)
            if not os.path.exists(src):
                print("MISSING", src)
                continue
            z.write(src, "%s.apk" % i)
    print(out, os.path.getsize(out))


if __name__ == "__main__":
    main()
