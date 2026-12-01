#!/usr/bin/env python3
"""Find a UI node by text or content-desc substring in a uiautomator
dump and print the centre of its bounds as 'x y'. Exit 1 if absent."""
import re
import sys
import xml.etree.ElementTree as ET

needle = sys.argv[1]
tree = ET.parse(sys.argv[2])
for node in tree.iter("node"):
    label = (node.get("text") or "") + " " + (node.get("content-desc") or "")
    if needle in label:
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds") or "")
        if m:
            x1, y1, x2, y2 = (int(v) for v in m.groups())
            print(f"{(x1 + x2) // 2} {(y1 + y2) // 2}")
            sys.exit(0)
sys.exit(1)
