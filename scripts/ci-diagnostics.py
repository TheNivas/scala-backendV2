"""Export only known platform events. Artifact contents bypass console masking."""
from contextlib import ExitStack
import json
import os
import re
from pathlib import Path

root = Path(os.environ["RUNNER_TEMP"])
logs = root / "platform-logs"
out = root / "failure-diagnostics"
out.mkdir(exist_ok=True)
uuid = r"[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}"
prefix = (r"\d{4}-\d\d-\d\d \d\d:\d\d:\d\d,\d{3} (?:INFO|ERROR) "
          r"traceId=(?:[0-9a-f]{32}|none) spanId=(?:[0-9a-f]{16}|none) ")
patterns = {
    "application.log": prefix + r'platform\.events \{"jobId":"' + uuid +
                       r'","attempt":\d+,"success":(?:true|false)\}',
    "error.log": prefix + r"platform\.errors requestId=" + uuid + r" status=5\d\d",
}


def filtered(name, line):
    if name in patterns:
        return line if re.fullmatch(patterns[name], line) else None
    try:
        event = json.loads(line)
        return json.dumps({key: event[key] for key, pattern in fields.items()
                           if re.fullmatch(pattern, str(event.get(key, "")))}, allow_nan=False)
    except (ValueError, AttributeError, RecursionError):
        return None


fields = {"requestId": uuid, "traceId": "[0-9a-f]{32}", "spanId": "[0-9a-f]{16}",
          "status": "[1-5][0-9]{2}", "seconds": r"\d+(?:\.\d+)?(?:[Ee]-?\d+)?",
          "method": "GET|HEAD|POST|PUT|PATCH|DELETE|OPTIONS"}
for name in ("access.log", *patterns):
    source = logs / name
    if not source.is_file() or source.is_symlink():
        continue
    with source.open(encoding="utf-8", errors="replace") as src, ExitStack() as stack:
        dst = None
        for line in src:
            safe = filtered(name, line.rstrip())
            if safe and safe != "{}":
                if dst is None:
                    dst = stack.enter_context((out / name).open("x"))
                print(safe, file=dst)
