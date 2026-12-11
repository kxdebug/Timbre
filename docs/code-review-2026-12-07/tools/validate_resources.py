"""Read source XML structurally and find potentially incompatible localized formats."""
import json
import re
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

root = Path(__file__).resolve().parents[3]
out = root / "docs/code-review-2026-12-07"
paths = subprocess.run(["git", "-c", "core.quotepath=false", "ls-files", "--cached", "--others", "--exclude-standard", "-z"], cwd=root, check=True, capture_output=True).stdout.decode("utf-8").split("\0")
xml_paths = sorted({p for p in paths if p.endswith(".xml") and "/src/" in p and "/build/" not in p and p.startswith(("app/", "core/", "features/", "navigation/")) and (root / p).is_file()})
errors = []
for path in xml_paths:
    try:
        ET.parse(root / path)
    except ET.ParseError as exc:
        errors.append({"path": path, "error": str(exc)})
format_pattern = re.compile(r"%(?:(\d+)\$)?[-#+ 0,(<]*\d*(?:\.\d+)?([tT]?[a-zA-Z%])")

def arguments(text):
    result = {}
    implicit = 0
    for match in format_pattern.finditer(text):
        conversion = match[2].lower()
        if conversion == "%" or conversion == "n":
            continue
        if match[1]:
            index = int(match[1])
        else:
            implicit += 1
            index = implicit
        family = "int" if conversion in {"d", "o", "x"} else "float" if conversion in {"a", "e", "f", "g"} else "time" if conversion.startswith("t") else "char" if conversion == "c" else "any"
        result[index] = family
    return result

base_path = "core/strings/src/main/res/values/strings.xml"
base = {}
for node in ET.parse(root / base_path).getroot():
    if node.tag == "string" and node.attrib.get("formatted") != "false":
        base[node.attrib.get("name")] = arguments("".join(node.itertext()))
candidates = []
for path in xml_paths:
    if not path.startswith("core/strings/src/main/res/values-") or not path.endswith("/strings.xml"):
        continue
    for node in ET.parse(root / path).getroot():
        if node.tag != "string" or node.attrib.get("formatted") == "false":
            continue
        name = node.attrib.get("name")
        expected = base.get(name)
        if not expected:
            continue
        actual = arguments("".join(node.itertext()))
        for index, family in actual.items():
            reference = expected.get(index)
            if reference is None or (family != "any" and reference != family):
                candidates.append({"path": path, "name": name, "argument": index, "baseType": reference, "localizedType": family})
report = {"xmlFilesParsed": len(xml_paths), "parseErrors": errors, "formatCandidates": candidates,
          "note": "Programmatic XML/format screening only; candidates require source and call-site review, not confirmed defects. It does not constitute line-by-line translation review.", "paths": xml_paths}
(out / "resource-validation.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
print(json.dumps({"xmlFilesParsed": len(xml_paths), "parseErrors": errors, "formatCandidates": candidates}, ensure_ascii=False, indent=2))
