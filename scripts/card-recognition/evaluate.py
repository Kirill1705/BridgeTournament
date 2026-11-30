#!/usr/bin/env python3
"""Score the ONNX model against the untouched archive and save charts and raw results."""

import argparse
import json
import time
from pathlib import Path, PurePosixPath
from zipfile import ZipFile

import cv2
import matplotlib
import numpy as np

from corner_model import make_session
from detector import BOX_START, RANK_START, STRIDE, SUIT_START, decode_output, prepare_image, unique_cards
from generate import CARDS, RANKS, SUITS, read_photo


matplotlib.use('Agg')
from matplotlib import pyplot as plt


TEST_DIR = 'cards/test_data/'
GROUPS = {
    'real_background/sorted': 'Обычный фон\nпо мастям',
    'real_background/unsorted': 'Обычный фон\nвперемешку',
    'random_background': 'Другие фоны',
    'damaged_test_data': 'Повреждённые',
    'wrong_data': 'Неверные',
}


def load_references(path):
    references = json.loads(path.read_text())
    for name, reference in references.items():
        key = 'cards' if 'cards' in reference else 'visible'
        values = reference[key].split()
        if len(set(values)) != len(values) or not set(values).issubset(CARDS):
            raise ValueError(f'Invalid card reference for {name}')
        if key == 'cards' and len(values) != 13:
            raise ValueError(f'Expected a complete hand for {name}')
        references[name] = (key, set(values))
    return references


def calibrate(model, validation, threads):
    session, size = make_session(model, threads)
    thresholds = (.12, .16, .20, .24, .27, .30, .34, .38, .42, .48, .54)
    totals = np.zeros((len(thresholds), 4), dtype=np.int64)
    examples = (validation / 'labels.jsonl').read_text().splitlines()
    for line in examples:
        sample = json.loads(line)
        tensor, transform = prepare_image(cv2.imread(str(validation / sample['image'])), size)
        output = session.run(None, {'image': tensor})[0][0]
        hits = decode_output(output, thresholds[0], transform)
        expected = {obj['card'] for obj in sample['objects']}
        for index, threshold in enumerate(thresholds):
            cards = unique_cards(hit for hit in hits if hit['score'] >= threshold)
            totals[index] += (len(cards & expected), len(cards - expected), len(expected - cards), cards == expected)
    curve = []
    for threshold, (tp, fp, fn, exact) in zip(thresholds, totals, strict=True):
        curve.append({'threshold': threshold, 'f1': float(2 * tp / max(1, 2 * tp + fp + fn)),
                      'exact_visible_set': float(exact / len(examples))})
    return max(curve, key=lambda row: (row['f1'], row['exact_visible_set']))['threshold'], curve


def real_cases(archive_path, references, model, threshold, threads):
    session, size = make_session(model, threads)
    session.run(None, {'image': np.zeros((1, 3, size, size), np.float32)})
    rows = []
    with ZipFile(archive_path) as archive:
        for name in sorted(archive.namelist()):
            if not (name.startswith(TEST_DIR) and name.lower().endswith('.jpg')):
                continue
            relative = name.removeprefix(TEST_DIR)
            group = str(PurePosixPath(relative).parent)
            kind, expected = references.get(relative, ('invalid' if group == 'wrong_data' else 'unlabelled', set()))
            if kind == 'unlabelled':
                raise ValueError(f'Missing reference for {relative}')
            image = read_photo(archive, name)
            started = time.perf_counter()
            tensor, transform = prepare_image(image, size)
            predicted = session.run(None, {'image': tensor})[0][0]
            hits = decode_output(predicted, threshold, transform)
            time_ms = (time.perf_counter() - started) * 1000
            cards = unique_cards(hits)
            rows.append({
                'file': relative, 'group': group, 'reference_kind': kind,
                'reference_cards': sorted(expected), 'predicted': sorted(cards),
                'correct_cards': sorted(cards & expected) if expected else None,
                'missed': sorted(expected - cards) if expected else None,
                'extra': sorted(cards - expected) if kind == 'cards' else None,
                'exact': cards == expected if kind == 'cards' else None,
                'candidate_hand': len(cards) == 13,
                'milliseconds': round(time_ms, 3), 'detections': hits,
            })
    if missing := references.keys() - {row['file'] for row in rows}:
        raise ValueError(f'Test files missing from archive: {sorted(missing)}')
    return rows, size


def stats(rows):
    full = [row for row in rows if row['reference_kind'] == 'cards']
    partial = [row for row in rows if row['reference_kind'] == 'visible']
    tp = sum(len(row['correct_cards']) for row in full)
    fp = sum(len(row['extra']) for row in full)
    fn = sum(len(row['missed']) for row in full)
    return {
        'photos': len(rows), 'full_references': len(full), 'partial_references': len(partial),
        'exact_hands': sum(row['exact'] for row in full),
        'candidate_hands': sum(row['candidate_hand'] for row in rows),
        'candidates_with_incorrect_cards': sum(row['candidate_hand'] and not row['exact'] for row in full),
        'true_positive_cards': tp, 'false_positive_cards': fp, 'false_negative_cards': fn,
        'precision': tp / (tp + fp) if tp + fp else None,
        'recall': tp / (tp + fn) if tp + fn else None,
        'f1': 2 * tp / (2 * tp + fp + fn) if 2 * tp + fp + fn else None,
        'partial_cards_found': sum(len(row['correct_cards']) for row in partial),
        'partial_known_cards': sum(len(row['reference_cards']) for row in partial),
    }


def training_plot(history, output):
    epochs = [row['epoch'] for row in history]
    figure, (loss_plot, score_plot) = plt.subplots(1, 2, figsize=(12.2, 4.7), layout='constrained')
    loss_plot.plot(epochs, [row['train_loss'] for row in history], 'o-', label='Обучение', color='#227D78')
    loss_plot.plot(epochs, [row['loss'] for row in history], 's-', label='Валидация', color='#B06D2E')
    loss_plot.set(title='Функция потерь', xlabel='Эпоха', xticks=epochs)
    score_plot.plot(epochs, [100 * row['f1'] for row in history], 'o-', label='F1 по картам', color='#227D78')
    score_plot.plot(epochs, [100 * row['exact_visible_set'] for row in history], 's-',
                    label='Совпали все видимые карты', color='#A44A69')
    score_plot.set(title='Синтетическая валидация', xlabel='Эпоха', ylabel='%', ylim=(0, 104), xticks=epochs)
    for axis in (loss_plot, score_plot):
        axis.grid(axis='y', alpha=.22)
        axis.legend(loc='best', frameon=False)
    figure.savefig(output / 'training.png', dpi=165)
    plt.close(figure)


def real_plot(metrics, output):
    figure, (cards, hands) = plt.subplots(1, 2, figsize=(14.2, 5.2), layout='constrained')
    groups = metrics['groups']
    scored = [key for key in GROUPS if groups[key]['full_references']]
    x = np.arange(len(scored))
    for name, label, offset, color in (('precision', 'Точность', -.17, '#227D78'), ('recall', 'Полнота', .17, '#B06D2E')):
        values = [100 * (groups[key][name] or 0) for key in scored]
        bars = cards.bar(x + offset, values, width=.33, label=label, color=color)
        cards.bar_label(bars, [f'{value:.0f}%' for value in values], padding=3, fontsize=9)
    cards.set(title='Карты на реальных фото с полной разметкой', ylabel='%', ylim=(0, 114),
              xticks=x, xticklabels=[f'{GROUPS[key]}\nn={groups[key]["full_references"]}' for key in scored])
    x = np.arange(len(GROUPS))
    total = [groups[key]['photos'] for key in GROUPS]
    candidate = [groups[key]['candidate_hands'] for key in GROUPS]
    exact = [groups[key]['exact_hands'] for key in GROUPS]
    total_bars = hands.bar(x - .23, total, width=.22, label='Кадры', color='#B6BBBF')
    candidates = hands.bar(x, candidate, width=.22, label='Модель нашла 13 карт', color='#B06D2E')
    exact_bars = hands.bar(x + .23, exact, width=.22, label='Все 13 верны', color='#227D78')
    hands.bar_label(total_bars, padding=3, fontsize=9)
    hands.bar_label(candidates, padding=3, fontsize=9, color='#9B581F')
    hands.bar_label(exact_bars, [str(value) if groups[key]['full_references'] else '—'
                                 for key, value in zip(GROUPS, exact, strict=True)],
                    padding=3, fontsize=9, color='#227D78')
    hands.set(title='Кандидаты и точно распознанные руки', ylabel='Кадры', ylim=(0, max(total) + 2),
              xticks=x, xticklabels=list(GROUPS.values()))
    for axis in (cards, hands):
        axis.legend(loc='upper right', frameon=False, fontsize=9)
        axis.grid(axis='y', alpha=.20)
        axis.set_axisbelow(True)
        axis.tick_params(axis='x', labelsize=9)
    figure.savefig(output / 'test-metrics.png', dpi=165)
    plt.close(figure)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('archive', type=Path)
    parser.add_argument('model', type=Path)
    parser.add_argument('history', type=Path)
    parser.add_argument('output', type=Path)
    parser.add_argument('--references', type=Path, default=Path(__file__).with_name('test_hands.json'))
    confidence = parser.add_mutually_exclusive_group()
    confidence.add_argument('--threshold', type=float, default=.27)
    confidence.add_argument('--validation', type=Path, help='Choose the threshold by F1 on synthetic validation')
    parser.add_argument('--threads', type=int, default=1)
    args = parser.parse_args()
    cv2.setNumThreads(1)
    references = load_references(args.references)
    threshold, calibration = (calibrate(args.model, args.validation, args.threads)
                              if args.validation else (args.threshold, None))
    rows, size = real_cases(args.archive, references, args.model, threshold, args.threads)
    groups = {group: stats([row for row in rows if row['group'] == group]) for group in GROUPS}
    ordinary = [row for row in rows if row['group'] not in ('damaged_test_data', 'wrong_data')]
    inference = np.array([row['milliseconds'] for row in rows])
    history = [json.loads(line) for line in args.history.read_text().splitlines()]
    metrics = {
        'test_images': len(rows), 'threshold': threshold, 'input_size': size, 'synthetic_calibration': calibration,
        'selected_epoch': max(history, key=lambda row: row['f1'])['epoch'],
        'ordinary': stats(ordinary), 'groups': groups,
        'latency_ms': {'median': float(np.median(inference)), 'p95': float(np.percentile(inference, 95)), 'threads': args.threads},
    }
    export = {
        'input': {'name': 'image', 'shape': [1, 3, size, size], 'order': 'BGR', 'scale': '1/255', 'letterbox_fill': 114},
        'output': {'name': 'predictions', 'stride': STRIDE, 'ranks': RANKS, 'suits': SUITS,
                   'rank_channels': [RANK_START, SUIT_START], 'suit_channels': [SUIT_START, BOX_START],
                   'box_channels': ['dx_logit', 'dy_logit', 'log_width_in_cells', 'log_height_in_cells'],
                   'center_channel': 0},
        'threshold': threshold,
    }
    args.output.mkdir(parents=True, exist_ok=True)
    for name, data in (('metrics', metrics), ('predictions', rows), ('model-spec', export)):
        (args.output / f'{name}.json').write_text(json.dumps(data, indent=2) + '\n')
    training_plot(history, args.output)
    real_plot(metrics, args.output)
    print(json.dumps(metrics, indent=2))


if __name__ == '__main__':
    main()
