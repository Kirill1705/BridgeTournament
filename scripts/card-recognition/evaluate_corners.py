#!/usr/bin/env python3
"""Calibrate a YOLO corner detector on synthetic scenes and evaluate real hands."""

import argparse
import json
from pathlib import Path, PurePosixPath
from time import perf_counter
from zipfile import ZipFile

import cv2
import numpy as np

from corner_model import MIN_DETECTION_SCORE, YoloDetector
from evaluate import GROUPS, TEST_DIR, load_references, plt, real_plot, stats
from generate import CARDS, read_photo


# Identical to the threshold grid used for the YOLO11s fan baseline.
THRESHOLDS = (MIN_DETECTION_SCORE, .12, .16, .20, .25, .30, .35, .40, .45, .50, .55, .60, .65, .70, .75, .80)


def calibrate(detector, dataset):
    cases = []
    images = sorted(path for path in (dataset / 'images' / 'val').iterdir()
                    if path.suffix.lower() in {'.jpg', '.jpeg', '.png'})
    if not images:
        raise ValueError(f'No validation images in {dataset}')
    for image in images:
        labels = dataset / 'labels' / 'val' / (image.stem + '.txt')
        expected = {CARDS[int(line.split()[0])] for line in labels.read_text().splitlines() if line.strip()}
        hits = detector(cv2.imread(str(image)), THRESHOLDS[0])
        cases.append((expected, hits))
    curve = []
    for threshold in THRESHOLDS:
        tp = fp = fn = exact = exact13 = 0
        for expected, hits in cases:
            predicted = {hit['card'] for hit in hits if hit['score'] >= threshold}
            tp += len(expected & predicted)
            fp += len(predicted - expected)
            fn += len(expected - predicted)
            exact += predicted == expected
            exact13 += predicted == expected and len(expected) == 13
        curve.append({'threshold': threshold, 'photos': len(cases), 'exact_visible': exact,
                      'full_13_photos': sum(len(expected) == 13 for expected, _ in cases),
                      'exact_13': exact13, 'precision': tp / max(tp + fp, 1),
                      'recall': tp / max(tp + fn, 1), 'f1': 2 * tp / max(2 * tp + fp + fn, 1)})
    return max(curve, key=lambda row: (row['f1'], row['exact_13'])), curve


def evaluate_archive(detector, archive_path, references, threshold):
    rows = []
    with ZipFile(archive_path) as archive:
        for name in sorted(archive.namelist()):
            if not (name.startswith(TEST_DIR) and name.lower().endswith('.jpg')):
                continue
            relative = name.removeprefix(TEST_DIR)
            group = str(PurePosixPath(relative).parent)
            if group not in GROUPS:
                raise ValueError(f'Unrecognized test group for {relative}')
            kind, expected = ('invalid', set()) if group == 'wrong_data' else references[relative]
            image = read_photo(archive, name)
            start = perf_counter()
            hits = detector(image, threshold)
            duration_ms = 1000 * (perf_counter() - start)
            predicted = {hit['card'] for hit in hits}
            rows.append({'file': relative, 'group': group, 'reference_kind': kind,
                         'reference_cards': sorted(expected), 'predicted': sorted(predicted),
                         'correct_cards': sorted(predicted & expected) if expected else None,
                         'missed': sorted(expected - predicted) if expected else None,
                         'extra': sorted(predicted - expected) if kind == 'cards' else None,
                         'exact': predicted == expected if kind == 'cards' else None,
                         'candidate_hand': len(predicted) == 13, 'milliseconds': round(duration_ms, 3),
                         'detections': hits})
    if missing := references.keys() - {row['file'] for row in rows}:
        raise ValueError(f'Missing referenced images: {sorted(missing)}')
    return rows


def comparison_plot(summary, baseline, model_name, output):
    figure, axis = plt.subplots(figsize=(9.1, 4.5), layout='constrained')
    x = np.arange(4)
    for values, offset, label, color in ((baseline, -.19, 'Веера · YOLO11s', '#64798b'),
                                          (summary, .19, f'Уголки · {model_name}', '#218477')):
        totals = values['full_references']
        scores = [100 * (values[key] or 0) for key in ('precision', 'recall', 'f1')]
        scores.append(100 * values['exact_hands'] / totals)
        bars = axis.bar(x + offset, scores, width=.36, label=label, color=color)
        labels = [f'{value:.1f}%' for value in scores[:3]] + [f'{values["exact_hands"]}/{totals}']
        axis.bar_label(bars, labels, padding=3)
    axis.set(title=f'{summary["full_references"]} реальных фото рук', ylabel='%', ylim=(0, 112),
             xticks=x, xticklabels=['Точность по картам', 'Полнота по картам', 'F1 по картам', 'Все 13 верны'])
    axis.grid(axis='y', alpha=.2)
    axis.set_axisbelow(True)
    axis.legend(loc='upper center', bbox_to_anchor=(.5, -.10), ncol=2, frameon=False)
    figure.savefig(output / 'comparison.png', dpi=155)
    plt.close(figure)


def score_known_hand_size(rows):
    exact = matched = extra = missed = 0
    for row in rows:
        expected = set(row['reference_cards'])
        if len(expected) != 13 or row['reference_kind'] != 'cards':
            raise ValueError(f'Expected a fully labelled 13-card hand in {row["file"]}')
        scores = {}
        for hit in row['detections']:
            card = hit['card']
            scores[card] = max(hit['score'], scores.get(card, 0))
        predicted = set(sorted(scores, key=scores.get, reverse=True)[:13])
        exact += predicted == expected
        matched += len(predicted & expected)
        extra += len(predicted - expected)
        missed += len(expected - predicted)
    return {'photos': len(rows), 'exact_hands': exact, 'true_positive_cards': matched,
            'false_positive_cards': extra, 'false_negative_cards': missed}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('model', type=Path)
    parser.add_argument('dataset', type=Path, help='YOLO dataset root with images/val and labels/val')
    parser.add_argument('archive', type=Path, help='Original photo archive')
    parser.add_argument('output', type=Path)
    parser.add_argument('--references', type=Path, default=Path(__file__).with_name('test_hands.json'))
    parser.add_argument('--baseline', type=Path, help='Real-test metrics.json from the fan YOLO11s run')
    parser.add_argument('--model-name', default='YOLO')
    parser.add_argument('--threads', type=int, default=1)
    args = parser.parse_args()
    cv2.setNumThreads(1)
    detector = YoloDetector(args.model, args.threads)
    chosen, curve = calibrate(detector, args.dataset)
    threshold = chosen['threshold']
    print(f'Synthetic F1 {chosen["f1"]:.4f}, threshold {threshold:g}', flush=True)
    rows = evaluate_archive(detector, args.archive, load_references(args.references), threshold)
    ordinary = [row for row in rows if row['group'] not in ('damaged_test_data', 'wrong_data')]
    summary = {'model': args.model_name, 'input_size': detector.size, 'threshold': threshold,
               'synthetic': chosen, 'synthetic_calibration': curve, 'ordinary': stats(ordinary),
               'ordinary_known_hand_size': score_known_hand_size(ordinary),
               'groups': {key: stats([row for row in rows if row['group'] == key]) for key in GROUPS}}
    args.output.mkdir(parents=True, exist_ok=True)
    for filename, data in (('metrics.json', summary), ('predictions.json', rows)):
        (args.output / filename).write_text(json.dumps(data, indent=2) + '\n')
    real_plot(summary, args.output)
    if args.baseline:
        baseline = json.loads(args.baseline.read_text())['ordinary']
        if baseline['full_references'] != len(ordinary):
            raise ValueError('Baseline uses a different number of labelled real hands')
        comparison_plot(summary['ordinary'], baseline, args.model_name, args.output)
    print(json.dumps(summary['ordinary'], indent=2))


if __name__ == '__main__':
    main()
