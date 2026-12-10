"""Export the nine Chinese Bot templates for clients that accept individual JSON imports."""
import argparse
import json
import subprocess
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

root = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("output", nargs="?", type=Path, default=root / "out/three-provinces-bot-presets.zip")
output = parser.parse_args().output
output.parent.mkdir(parents=True, exist_ok=True)

# Serialize with the same format used by the Bot editor and check the extracted files with its importer.
imports = """
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { threeProvincesRoles as roles } from './src/shared/three-provinces.ts';
import { exportBotTemplate, readBotTemplate } from './web/src/project-bot-template.ts';
"""
node = ["node", "--import", "tsx", "--input-type=module", "-e"]
export = "console.log(JSON.stringify(roles.map(role => exportBotTemplate(role))));"
contents = json.loads(subprocess.check_output(node + [imports + export], cwd=root, encoding="utf-8"))
with ZipFile(output, "w", ZIP_DEFLATED) as archive:
    for index, content in enumerate(contents, 1):
        name = json.loads(content)["name"]
        archive.writestr(f"{index:02}-{name}.json", content + "\n")

with ZipFile(output) as archive:
    extracted = [archive.read(entry).decode("utf-8") for entry in archive.namelist()]
verify = """
const templates = JSON.parse(readFileSync(0, 'utf8')).map(readBotTemplate);
assert.deepEqual(templates, roles.map(({ name, instructions }) => ({ name, instructions })));
"""
subprocess.run(node + [imports + verify], cwd=root, input=json.dumps(extracted), encoding="utf-8", check=True)
print(f"{output} ({len(extracted)} verified templates)")
