"""Print text from a `uiautomator dump` XML read from stdin.

Usage:
  ui_text.py --all          every non-empty text and content-desc, one per line
  ui_text.py --id RES_ID    the text of the node with that resource-id (e.g. pkg:id/name)
Exits 1 if --id matches nothing.
"""
import sys
import xml.etree.ElementTree as ET


def main() -> int:
    root = ET.fromstring(sys.stdin.read())
    if sys.argv[1:2] == ["--all"]:
        for node in root.iter("node"):
            for attr in ("text", "content-desc"):
                value = node.get(attr)
                if value:
                    print(value.replace("\n", " "))
        return 0
    if sys.argv[1:2] == ["--id"] and len(sys.argv) > 2:
        for node in root.iter("node"):
            if node.get("resource-id") == sys.argv[2]:
                print(node.get("text") or "")
                return 0
        return 1
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main())
