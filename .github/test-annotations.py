"""Turns JUnit XML results into GitHub annotations, so each test's outcome shows on the run page."""
import glob, os, sys
import xml.etree.ElementTree as ET

root = sys.argv[1]
for path in glob.glob(os.path.join(root, "**", "*.xml"), recursive=True):
    try:
        tree = ET.parse(path)
    except ET.ParseError:
        continue
    for case in tree.iter("testcase"):
        name = case.get("classname", "").split(".")[-1] + "." + case.get("name", "")
        bad = case.find("failure")
        if bad is None:
            bad = case.find("error")
        if bad is not None:
            text = (bad.get("message") or "") + " | " + (bad.text or "")
            text = " ".join(text.split())[:1800].replace("::", ": :")
            print(f"::error title=FAILED {name}::{text}")
        elif case.find("skipped") is not None:
            print(f"::notice title=skipped {name}::skipped")
        else:
            print(f"::notice title=passed {name}::passed in {case.get('time')}s")
    out = tree.getroot().find("system-out")
    if out is not None and out.text:
        for line in out.text.splitlines():
            if line.strip():
                print(f"::notice title=output::{line.strip()[:300]}")
