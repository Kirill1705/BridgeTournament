#!/usr/bin/env python3
"""Compare the same validation scenes with barcodes present and erased."""

import argparse
import json
import shutil
from pathlib import Path

import cv2
import numpy as np

from detector import decode_output, prepare_image, unique_cards
from evaluate import make_session, plt
from generate import corner_regions, generate


def erase_barcode(texture):
    image = texture[:, :, :3].copy()
    height, width = image.shape[:2]
    band_height = round(height * .073)
    left, right = round(width * .50), round(width * .818)
    for view in (image, image[::-1, ::-1]):
        band = view[:band_height, left:right]
        hsv = cv2.cvtColor(band, cv2.COLOR_BGR2HSV)
        dark = (hsv[:, :, 1] < 75) & (hsv[:, :, 2] < 160)
        columns = np.flatnonzero(dark.sum(axis=0) >= 4)
        if not len(columns):
            continue
        rows = np.flatnonzero(dark[:, columns].any(axis=1))
        x0, x1 = left + max(0, columns[0] - 2), left + min(right - left, columns[-1] + 3)
        bottom = min(band_height, rows[-1] + 2)
        neighbors = np.concatenate((view[:bottom, x0-8:x0].reshape(-1, 3),
                                    view[:bottom, x1:x1+8].reshape(-1, 3)))
        paper = neighbors[(neighbors.min(axis=1) > 145) & (np.ptp(neighbors, axis=1) < 45)]
        if not len(paper):
            paper = image.reshape(-1, 3)
            paper = paper[(paper.min(axis=1) > 145) & (np.ptp(paper, axis=1) < 45)]
        patch = view[:bottom, x0:x1]
        colored = cv2.cvtColor(patch, cv2.COLOR_BGR2HSV)[:, :, 1] >= 80
        patch[~colored] = np.median(paper, axis=0).astype(np.uint8)
    return np.dstack((image, texture[:, :, 3]))


def create_variant(assets, variant, output, size, seed, count):
    (variant / 'deck').mkdir(parents=True, exist_ok=True)
    shutil.copytree(assets / 'backgrounds', variant / 'backgrounds', dirs_exist_ok=True)
    for path in sorted((assets / 'deck').glob('*.png')):
        original = cv2.imread(str(path), cv2.IMREAD_UNCHANGED)
        updated = erase_barcode(original)
        for original_corner, updated_corner in zip(corner_regions(original), corner_regions(updated), strict=True):
            for original_glyph, updated_glyph in zip(original_corner, updated_corner, strict=True):
                np.testing.assert_array_equal(original_glyph, updated_glyph, err_msg=path.name)
        cv2.imwrite(str(variant / 'deck' / path.name), updated)
    generate(variant, output, count, size, seed, preview=False)


def matched_scores(original, modified, model, threshold):
    labels = (original / 'labels.jsonl').read_bytes()
    if labels != (modified / 'labels.jsonl').read_bytes():
        raise ValueError('The compared scenes must have identical annotations')
    session, size = make_session(model, 1)
    counts = []
    changed = 0
    for line in labels.splitlines():
        scene = json.loads(line)
        expected = {obj['card'] for obj in scene['objects']}
        found_sets = []
        for folder in (original, modified):
            image, transform = prepare_image(cv2.imread(str(folder / scene['image'])), size)
            predicted = session.run(None, {'image': image})[0][0]
            found_sets.append(unique_cards(decode_output(predicted, threshold, transform)))
        changed += found_sets[0] != found_sets[1]
        counts.append([(len(found & expected), len(found - expected), len(expected - found), found == expected)
                       for found in found_sets])
    return np.array(counts, dtype=np.int64), changed


def summarize(totals):
    tp, fp, fn, exact = totals.T
    return np.array((tp / np.maximum(1, tp + fp), tp / np.maximum(1, tp + fn),
                     2 * tp / np.maximum(1, 2 * tp + fp + fn), exact)).T


def write_report(counts, changed, threshold, output):
    original, modified = summarize(counts.sum(axis=0))
    rng = np.random.default_rng(2026)
    indices = rng.integers(0, len(counts), size=(2000, len(counts)))
    resamples = counts[indices].sum(axis=1)
    f1_with = summarize(resamples[:, 0])[:, 2]
    f1_without = summarize(resamples[:, 1])[:, 2]
    low, high = np.percentile(f1_without - f1_with, [2.5, 97.5])
    keys = ('precision', 'recall', 'f1', 'exact_visible_count')
    metrics = {'scenes': len(counts), 'changed_predictions': changed, 'threshold': threshold,
               'with_barcodes': dict(zip(keys, original.tolist(), strict=True)),
               'without_barcodes': dict(zip(keys, modified.tolist(), strict=True)),
               'f1_delta': float(modified[2] - original[2]), 'f1_delta_bootstrap_95': [float(low), float(high)]}
    output.mkdir(parents=True, exist_ok=True)
    (output / 'barcodes.json').write_text(json.dumps(metrics, indent=2) + '\n')
    figure, axis = plt.subplots(figsize=(8.2, 4.3), layout='constrained')
    x = np.arange(3)
    for values, offset, label, color in ((original, -.17, 'Со штрихкодами', '#227D78'),
                                         (modified, .17, 'Со стёртыми штрихкодами', '#B06D2E')):
        bars = axis.bar(x + offset, 100 * values[:3], width=.33, color=color, label=label)
        axis.bar_label(bars, [f'{100 * value:.1f}%' for value in values[:3]], padding=3)
    axis.grid(axis='y', alpha=.2)
    axis.set_axisbelow(True)
    axis.set(title=f'Проверка штрихкодов на {len(counts)} парах синтетических кадров', ylabel='%', ylim=(0, 108),
             xticks=x, xticklabels=['Точность', 'Полнота', 'F1'])
    axis.legend(loc='upper right', frameon=False)
    figure.savefig(output / 'barcodes.png', dpi=165)
    plt.close(figure)
    print(json.dumps(metrics, indent=2))


def main():
    cv2.setNumThreads(1)
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    make = commands.add_parser('generate')
    make.add_argument('assets', type=Path)
    make.add_argument('variant_assets', type=Path)
    make.add_argument('output', type=Path)
    make.add_argument('--size', type=int, default=448)
    make.add_argument('--seed', type=int, default=916)
    make.add_argument('--count', type=int, default=240)
    score = commands.add_parser('score')
    score.add_argument('original', type=Path)
    score.add_argument('modified', type=Path)
    score.add_argument('model', type=Path)
    score.add_argument('report', type=Path)
    score.add_argument('--threshold', type=float, required=True)
    args = parser.parse_args()
    if args.command == 'generate':
        create_variant(args.assets, args.variant_assets, args.output, args.size, args.seed, args.count)
    else:
        counts, changed = matched_scores(args.original, args.modified, args.model, args.threshold)
        write_report(counts, changed, args.threshold, args.report)


if __name__ == '__main__':
    main()
