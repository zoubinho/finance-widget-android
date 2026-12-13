"""Find a node in a `uiautomator dump` XML (read from stdin) and print its centre as "x y".

Usage: ui_find.py TEXT [--contains]
       ui_find.py RES_ID --id
Matches the node's text or content-desc, or with --id its resource-id (Compose test tags).
Exits 1 if nothing matches.
"""
import re
import sys
import xml.etree.ElementTree as ET


def main() -> int:
    target = sys.argv[1]
    contains = "--contains" in sys.argv[2:]
    attrs = ("resource-id",) if "--id" in sys.argv[2:] else ("text", "content-desc")
    root = ET.fromstring(sys.stdin.read())
    for node in root.iter("node"):
        for attr in attrs:
            value = node.get(attr) or ""
            if (target in value) if contains else (value == target):
                m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
                if m:
                    x1, y1, x2, y2 = map(int, m.groups())
                    print((x1 + x2) // 2, (y1 + y2) // 2)
                    return 0
    return 1


if __name__ == "__main__":
    sys.exit(main())
