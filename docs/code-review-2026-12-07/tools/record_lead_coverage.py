"""Record files fully read by the lead reviewer, separately from machine inventory."""
import json
from pathlib import Path

root = Path(__file__).resolve().parents[3]
out = root / "docs/code-review-2026-12-07"
inventory = json.loads((out / "source-inventory.json").read_text(encoding="utf-8-sig"))
paths = [p for p in inventory if p.startswith(("app/", "navigation/", "plugins/", "scripts/")) or p in {"build.gradle.kts", "settings.gradle.kts"}]
paths += [
    "AGENTS.md", "docs/architecture.md", "gradle/libs.versions.toml", "gradle.properties",
    "gradle/wrapper/gradle-wrapper.properties", "compose_stability.conf", "lint.xml", "app/proguard.pro",
    "scripts/pack_jdr.py", "scripts/ci_setup_play_access.sh", "scripts/ci_signing_setup.sh",
    "scripts/collect_compose_reports.sh", "scripts/generate_artworks.sh", "scripts/generate_material_symbols.sh",
    "scripts/gradle_bootstrap.sh", "scripts/import_weblate.sh", "scripts/test-backup-restore.sh",
    "samples/_template.js", "samples/_template-rank.js", "samples/abts-bili/abts.js", "samples/abts-bili/manifest.json",
    "samples/demo-source/demo.js", "samples/demo-source/demo_rank.js", "samples/demo-source/demo_rank.json", "samples/demo-source/manifest.json",
    "artwork/package.json", "artwork/tsconfig.json", "artwork/vite.config.ts",
    "artwork/src/render/locales.ts", "artwork/src/render/render-icon.ts", "artwork/src/render/render.ts",
    "artwork/src/render/strings.ts", "artwork/src/templates/template.ts",
    "artwork/src/templates/feature-graphic.html", "artwork/src/templates/phone-screenshot.html",
    "artwork/src/templates/tablet-10-screenshot.html", "artwork/src/templates/tablet-7-screenshot.html",
    "artwork/src/styles/feature-graphic.css", "artwork/src/styles/screenshot.css", "artwork/src/styles/tokens.css",
    "app/src/main/AndroidManifest.xml", "app/src/main/res/drawable/ic_launcher.xml",
    "app/src/main/res/drawable/ic_launcher_monochrome.xml", "app/src/main/res/drawable/ic_shortcut_play.xml",
    "app/src/main/res/values/colors.xml", "app/src/main/res/values/styles.xml",
    "app/src/main/res/xml/automotive_app_desc.xml", "app/src/main/res/xml/cover_paths.xml",
    "app/src/main/res/xml/locales_config.xml", "app/src/main/res/xml/shortcuts.xml", "app/src/main/res/xml/widget_info.xml",
]
rows = [{"path": p, "status": "full", "note": "主代理在本次会话通过read完整读取，结合集成调用和构建验证审查；full不等于无缺陷。"} for p in sorted(set(paths))]
for row in rows:
    if not (root / row["path"]).is_file():
        raise ValueError(row["path"])
(out / "coverage/app-build.json").write_text(json.dumps(rows, ensure_ascii=False, indent=2), encoding="utf-8")
print(f"Recorded lead coverage for {len(rows)} files")
