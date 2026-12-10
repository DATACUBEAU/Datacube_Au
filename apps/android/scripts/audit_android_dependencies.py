"""Query OSV for the Maven components Gradle selected for each release edition."""
import json
from pathlib import Path
import sys
from urllib.request import Request, urlopen


def read_inventory(path):
    modules = set()
    for line in path.read_text().splitlines():
        fields = line.split(":")
        if len(fields) != 3 or not all(field and field.strip() == field for field in fields):
            raise ValueError(f"Invalid resolved module in {path}")
        modules.add(tuple(fields))
    if not modules:
        raise ValueError(f"Empty dependency inventory: {path}")
    return modules


def query_osv(queries):
    request = Request("https://api.osv.dev/v1/querybatch",
                      data=json.dumps({"queries": queries}).encode(),
                      headers={"Content-Type": "application/json"})
    with urlopen(request, timeout=30) as response:
        return json.load(response)["results"]


def vulnerabilities(modules, query=query_osv):
    results = {}
    ordered = sorted(modules)
    for start in range(0, len(ordered), 1000):
        batch = ordered[start:start + 1000]
        queries = [{"package": {"ecosystem": "Maven", "name": f"{group}:{name}"},
                    "version": version} for group, name, version in batch]
        rows = query(queries)
        if not isinstance(rows, list) or len(rows) != len(batch):
            raise ValueError("Incomplete OSV response")
        for module, row in zip(batch, rows):
            if not isinstance(row, dict) or row.get("next_page_token") or set(row) - {"vulns"}:
                raise ValueError("Incomplete OSV result for " + ":".join(module))
            advisories = row.get("vulns", [])
            if not isinstance(advisories, list):
                raise ValueError("Invalid OSV advisories")
            if advisories:
                results[module] = [advisory["id"] for advisory in advisories]
    return results


def main(paths):
    inventories = {path: read_inventory(path) for path in paths}
    findings = vulnerabilities(set.union(*inventories.values()))
    for path, modules in inventories.items():
        print(f"{path}: {len(modules)} resolved Maven components")
        for module in sorted(modules & findings.keys()):
            print(":".join(module), ", ".join(findings[module]))
    return int(bool(findings))


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit("Pass the resolved inventory for each audited edition.")
    sys.exit(main([Path(arg) for arg in sys.argv[1:]]))
