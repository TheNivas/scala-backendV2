"""Generate YAML route comments from the canonical OpenAPI operations."""
import json
import re
import sys
from pathlib import Path

paths = json.loads(Path("docs/api/openapi.yaml").read_text())["paths"]


def render(file, prefix=""):
    path = Path("conf", file)
    lines = path.read_text().splitlines()
    out = []
    for line in lines:
        if line.startswith("###"):
            continue
        if line.startswith("-> "):
            _, mount, module = line.split()
            render(module.split(".")[0] + ".routes", prefix + mount)
        if line.startswith(("GET ", "POST ", "DELETE ", "PUT ")):
            method, route, *_ = line.split()
            key = re.sub(r":(\w+)", r"{\1}", prefix + route)
            operation = paths[key][method.lower()]
            block = ["###"]
            for name, value in operation.items():
                if name == "responses":
                    block.append("### responses:")
                    for status, response in value.items():
                        block.append(f'###   "{status}": {json.dumps(response)}')
                else:
                    block.append(f"### {name}: {json.dumps(value)}")
            block.append("###")
            index = len(out) - int(bool(out) and out[-1].startswith("+ "))
            out[index:index] = block
        out.append(line)
    if "--check" in sys.argv:
        if lines != out:
            raise SystemExit(f"Outdated metadata in {path}")
    else:
        path.write_text("\n".join(out) + "\n")


render("routes")
