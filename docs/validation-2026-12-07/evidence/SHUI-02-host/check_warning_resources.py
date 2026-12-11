from __future__ import annotations

import difflib
import hashlib
import json
from pathlib import Path
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[4]
evidence = Path(__file__).resolve().parent
baseline = root / ".device-validation/review-fixes-20261207/r5b-workspace"
relative_test = Path("app/src/androidTest/kotlin/voice/app/SharedExtensionRegressionDeviceTest.kt")
relative_fixture = Path("app/src/androidTest/kotlin/voice/app/SharedExtensionDeviceFixtures.kt")
before_test = (baseline / relative_test).read_text(encoding="utf-8")
after_test = (root / relative_test).read_text(encoding="utf-8")
expected = before_test.replace(
    "import androidx.compose.ui.platform.LocalContext\n",
    "import androidx.compose.ui.platform.LocalContext\nimport androidx.compose.ui.platform.LocalResources\n",
).replace(
    "        LocalConfiguration provides fixture.localeContext.resources.configuration,\n",
    "        LocalConfiguration provides fixture.localeContext.resources.configuration,\n        LocalResources provides fixture.localeContext.resources,\n",
)
assert expected == after_test, "The only test changes must be the LocalResources import and provider"
assert (baseline / relative_fixture).read_bytes() == (root / relative_fixture).read_bytes(), "Support fixture must remain frozen"

resources = []
for locale in ("values", "values-zh-rCN"):
    relative = Path(f"core/strings/src/main/res/{locale}/strings.xml")
    path = root / relative
    parsed = ET.parse(path).getroot()
    matches = [item for item in parsed.findall("string") if item.attrib.get("name") == "extensions_uninstall_confirm"]
    assert len(matches) == 1
    resources.append({
        "path": relative.as_posix(),
        "xmlParsed": True,
        "confirmationCount": len(matches),
        "confirmation": matches[0].text,
        "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
    })

summary = {
    "kind": "host static resource and frozen-test verification; not Android execution",
    "testDeltaLimitedToLocalResourcesImportAndProvider": True,
    "testOracleAndTimeoutsUnchanged": True,
    "supportFixtureByteIdenticalToBaselineArchive": True,
    "resources": resources,
    "testSha256": hashlib.sha256((root / relative_test).read_bytes()).hexdigest(),
    "testDiff": "".join(difflib.unified_diff(before_test.splitlines(True), after_test.splitlines(True), fromfile="baseline-test", tofile="locale-bound-test")),
}
with (evidence / "summary.json").open("x", encoding="utf-8") as output:
    json.dump(summary, output, indent=2, ensure_ascii=False)
    output.write("\n")
print(json.dumps(summary, ensure_ascii=False, indent=2))
