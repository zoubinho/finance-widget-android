"""Report which widget list rows and range chips are drawn highlighted.

Usage: ui_highlights.py SCREENSHOT.png UI_DUMP.xml
Prints, e.g.  "rows: LVMH|MC.PA|388.00|+0.34%",  "chips: 1Y",  "background: 32 36 48 luma=35"  and  "widget: 1024x997".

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


def label_of(node):
    """All texts of a clickable, joined by "|": a row reads "DBS|D05.SI|62.41|+0.47%", a chip "1D"."""
    texts = [n.get("text") for n in node.iter("node") if n.get("class", "").endswith("TextView") and n.get("text")]
    return "|".join(texts) if texts else None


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
    widget = next((n for n in root.iter("node") if n.get("package") == WIDGET_PACKAGE), None)
    if widget is None:
        print("widget not on screen", file=sys.stderr)
        return 2
    x1, y1, x2, y2 = bounds(widget)
    background = sample(img, (x1 + 4, y1, x2, y2))  # x1 + 12: inside the root padding
    # A list item can expose both its wrapper and its row as clickable; keep the innermost box.
    boxes = {}
    for node in root.iter("node"):
        if node.get("package") != WIDGET_PACKAGE or node.get("clickable") != "true":
            continue
        label = label_of(node)
        if label is None:
            continue
        box = bounds(node)
        area = (box[2] - box[0]) * (box[3] - box[1])
        if label not in boxes or area < boxes[label][1]:
            boxes[label] = (box, area)
    rows = [(label, b) for label, (b, _) in boxes.items() if label not in CHIP_LABELS]
    chips = [(label, b) for label, (b, _) in boxes.items() if label in CHIP_LABELS]
    print("rows: " + "; ".join(highlighted(img, rows, background)))
    print("chips: " + "; ".join(highlighted(img, chips, background)))
    r, g, b = background
    print(f"background: {r} {g} {b} luma={round(0.299 * r + 0.587 * g + 0.114 * b)}")
    print(f"widget: {x2 - x1}x{y2 - y1}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
