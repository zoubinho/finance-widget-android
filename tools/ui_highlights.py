"""Report which widget list rows and range chips are drawn highlighted.

Usage: ui_highlights.py SCREENSHOT.png UI_DUMP.xml
Prints two lines, e.g.  "rows: MC.PA"  and  "chips: 1Y".

Highlight state is not in the accessibility tree, so this samples the screenshot just inside the
left edge of each clickable row or chip and reports the ones whose colour differs from the widget's
own background, sampled inside the root's left padding.
"""
import re
import sys
import xml.etree.ElementTree as ET
from PIL import Image

CHIP_LABELS = {"1D", "5D", "1M", "1Y"}
WIDGET_PACKAGE = "dev.marketwidget"


def bounds(node):
    return tuple(map(int, re.findall(r"\d+", node.get("bounds", ""))))


def first_text(node):
    for n in node.iter("node"):
        if n.get("class", "").endswith("TextView") and n.get("text"):
            return n.get("text")
    return None


def sample(img, box):
    x1, y1, x2, y2 = box
    x = min(x1 + 8, x2 - 1)
    y = (y1 + y2) // 2
    pixels = [img.getpixel((x + dx, y + dy)) for dx in (-1, 0, 1) for dy in (-1, 0, 1)]
    return tuple(sum(p[i] for p in pixels) // len(pixels) for i in range(3))


def highlighted(img, items, background):
    """items: [(label, box)] -> labels whose sample differs from the widget background."""
    def far(c):
        return sum(abs(a - b) for a, b in zip(c, background)) > 24

    return [label for label, box in items if far(sample(img, box))]


def main() -> int:
    img = Image.open(sys.argv[1]).convert("RGB")
    root = ET.parse(sys.argv[2]).getroot()
    widget = next(n for n in root.iter("node") if n.get("package") == WIDGET_PACKAGE)
    x1, y1, x2, y2 = bounds(widget)
    background = sample(img, (x1 + 4, y1, x2, y2))  # x1 + 12: inside the root padding
    rows, chips = [], []
    for node in root.iter("node"):
        if node.get("package") != WIDGET_PACKAGE or node.get("clickable") != "true":
            continue
        label = first_text(node)
        if label is None:
            continue
        box = bounds(node)
        (chips if label in CHIP_LABELS else rows).append((label, box))
    print("rows: " + " ".join(highlighted(img, rows, background)))
    print("chips: " + " ".join(highlighted(img, chips, background)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
