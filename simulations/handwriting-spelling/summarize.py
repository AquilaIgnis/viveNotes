"""Summarizes a SpellingPageDiagnosticTest dump of one page.

Prints each line's recognizer readings with per-word mean character scores and optical x-ranges,
the line's gap-separated stroke groups, the words the app kept and the marks it would show. Then
squeezes one paragraph vertically to see how much tighter its lines can be written before the
temporal line splitter merges them.

    python3 summarize.py groups.json [y]

With `y`, the ink below that page coordinate is squeezed towards its top line.
"""
import json
import re
import statistics
import sys


def median(values: list[float]) -> float:
    return statistics.median(values) if values else 0.0


def left_edge(item: tuple[str, list[float]]) -> float:
    return item[1][0]


def word_groups(boxes: list[tuple[str, list[float]]]) -> list[list[tuple[str, list[float]]]]:
    """The app's gap split of one line: a gap wider than 0.28 of the line height starts a word."""
    top = min(box[1] for _, box in boxes)
    bottom = max(box[3] for _, box in boxes)
    threshold = max(6.0, (bottom - top) * 0.28)
    words: list[list[tuple[str, list[float]]]] = []
    right = float("-inf")
    for stroke_id, box in sorted(boxes, key=left_edge):
        if words and box[0] - right <= threshold:
            words[-1].append((stroke_id, box))
            right = max(right, box[2])
        else:
            words.append([(stroke_id, box)])
            right = box[2]
    return words


def print_line(group: dict) -> None:
    boxes = [(stroke["id"], stroke["bounds"]) for stroke in group["strokes"]]
    spans = [(round(min(box[0] for _, box in word)), round(max(box[2] for _, box in word)))
             for word in word_groups(boxes)]
    left, top, right, bottom = group["bounds"]
    margin = (bottom - top) * 0.08
    width = right - left + 2 * margin
    print(f"== {group['id']} ({left:.0f},{top:.0f},{right:.0f},{bottom:.0f}) stroke groups {spans}")
    for call in group["calls"]:
        text = call["text"]
        trimmed = text.strip()
        start = text.index(trimmed) if trimmed else 0
        print(f"  reading {call['index']} confidence {call['confidence']:.3f} {text!r}")
        for match in re.finditer(r"\S+", trimmed):
            scores = call["scores"][start + match.start(): start + match.end()]
            x0 = left - margin + call["edges"][match.start()] * width
            x1 = left - margin + call["edges"][match.end()] * width
            letters = " ".join(f"{char}{int(score * 100):02d}" for char, score in zip(match.group(), scores))
            print(f"    {match.group()!r:16s} mean {sum(scores) / len(scores):.3f} x {x0:.0f}..{x1:.0f}  {letters}")


def line_sizes(strokes: list[list[float]]) -> list[int]:
    """The app's temporal line split over strokes in writing order: the stroke count of each line."""
    heights = [box[3] - box[1] for box in strokes]
    middle = median(heights)
    typical = max(median([height for height in heights if height >= middle]), 1.0)
    downward = max(typical * 1.1, 24.0)
    return_left = max(typical * 2.0, 48.0)
    sizes = [0]
    centers: list[float] = []
    first: list[float] | None = None
    rightmost = float("-inf")
    for box in strokes:
        left, top, right, bottom = box
        x = (left + right) / 2
        y = (top + bottom) / 2
        if centers:
            base = median(centers)
        elif first is not None:
            base = (first[1] + first[3]) / 2
        else:
            base = y
        distance = abs(y - base)
        if sizes[-1] and distance > downward and (x < rightmost - return_left or distance > downward * 2):
            sizes.append(0)
            centers = []
            rightmost = float("-inf")
            first = None
        if first is None:
            first = box
        sizes[-1] += 1
        if bottom - top >= typical * 0.45:
            centers.append(y)
        rightmost = max(rightmost, right)
    return sizes


def line_count(strokes: list[list[float]]) -> int:
    """Lines of more than two strokes: the app folds a stray dot or cross back into its line."""
    sizes = line_sizes(strokes)
    return sum(1 for size in sizes if size > 2) or sum(1 for size in sizes if size)


def squeeze(strokes: list[list[float]], below: float) -> None:
    """Prints the page's line count with the strokes under `below` pulled closer together."""
    inside = [box[1] > below for box in strokes]
    if not any(inside):
        return
    top = min(box[1] for box, moved in zip(strokes, inside) if moved)
    for factor in (1.0, 0.9, 0.8, 0.7, 0.65, 0.6, 0.5):
        squeezed = []
        for box, moved in zip(strokes, inside):
            left, box_top, right, bottom = box
            center = (box_top + bottom) / 2
            shift = top + (center - top) * factor - center if moved else 0.0
            squeezed.append([left, box_top + shift, right, bottom + shift])
        print(f"  line spacing x{factor:.2f}: {line_count(squeezed)} lines")


def main(path: str, below: float | None) -> None:
    data = json.load(open(path))
    for group in data["groups"]:
        print_line(group)
    if "words" in data:
        print("Words kept (* flagged):")
        for word in data["words"]:
            print(f"  {'*' if word['flagged'] else ' '} {word['text']:12s} alternatives {word['alternatives']}")
    if "marks" in data:
        print("Marks shown:")
        for mark in data["marks"]:
            print(f"  {mark['text']:12s} bottom {mark['bottom']:.0f} underline {mark['underline']:.0f} "
                  f"suggestions {mark['suggestions']}")
    if below is not None:
        print(f"Line splitting with the ink below y={below:.0f} squeezed vertically:")
        squeeze([stroke["bounds"] for stroke in data["strokes"]], below)


if __name__ == "__main__":
    main(sys.argv[1], float(sys.argv[2]) if len(sys.argv) > 2 else None)
