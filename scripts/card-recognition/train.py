#!/usr/bin/env python3
"""Train the corner detector with synthetic data, and export the best epoch to ONNX."""

import argparse
import json
import time
from pathlib import Path

import cv2
import numpy as np
import torch
import torch.nn.functional as F
from torch.utils.data import DataLoader, Dataset

from detector import BOX_START, RANK_START, STRIDE, SUIT_START, CardDetector, decode_output, unique_cards
from generate import RANKS, SUITS


MAX_OBJECTS = 64


class Hands(Dataset):
    def __init__(self, root, size):
        self.root = root
        self.size = size
        self.grid = size // STRIDE
        with (root / 'labels.jsonl').open() as source:
            self.examples = [json.loads(line) for line in source]

    def __len__(self):
        return len(self.examples)

    def __getitem__(self, index):
        example = self.examples[index]
        image = cv2.imread(str(self.root / example['image']))
        if image.shape[:2] != (self.size, self.size):
            raise ValueError(f'{example["image"]} has shape {image.shape}, expected {self.size} square')
        heat = np.zeros((self.grid, self.grid), np.float32)
        locations = np.zeros(MAX_OBJECTS, np.int64)
        ranks = np.zeros(MAX_OBJECTS, np.int64)
        suits = np.zeros(MAX_OBJECTS, np.int64)
        boxes = np.zeros((MAX_OBJECTS, 4), np.float32)
        present = np.zeros(MAX_OBJECTS, np.float32)
        used = set()
        for position, obj in enumerate(example['objects']):
            x, y, w, h = (value / STRIDE for value in obj['box'])
            cx, cy = x + w / 2, y + h / 2
            col, row = int(cx), int(cy)
            if not (0 <= col < self.grid and 0 <= row < self.grid) or (row, col) in used:
                continue
            used.add((row, col))
            mark_center(heat, row, col, min(3, max(1, round(min(w, h) / 4))))
            locations[position] = row * self.grid + col
            rank, suit = obj['card']
            ranks[position] = RANKS.index(rank)
            suits[position] = SUITS.index(suit)
            boxes[position] = (cx - col, cy - row, np.log(w), np.log(h))
            present[position] = 1
        return image, heat, locations, ranks, suits, boxes, present


def mark_center(heat, row, col, radius):
    lo_y, hi_y = max(0, row - radius), min(heat.shape[0], row + radius + 1)
    lo_x, hi_x = max(0, col - radius), min(heat.shape[1], col + radius + 1)
    y, x = np.ogrid[lo_y:hi_y, lo_x:hi_x]
    gaussian = np.exp(-((y - row) ** 2 + (x - col) ** 2) / (2 * (.48 * radius) ** 2))
    area = heat[lo_y:hi_y, lo_x:hi_x]
    np.maximum(area, gaussian, out=area)


def criterion(predicted, heat, locations, ranks, suits, boxes, present):
    flat = predicted.flatten(2)
    center_logits = predicted[:, 0]
    center_prob = center_logits.sigmoid()
    is_center = heat.eq(1)
    center_loss = -torch.where(
        is_center,
        F.logsigmoid(center_logits) * (1 - center_prob).square(),
        F.logsigmoid(-center_logits) * center_prob.square() * (1 - heat).pow(4),
    ).sum()
    positive_count = present.sum().clamp(min=1)
    values = flat.gather(2, locations[:, None].expand(-1, flat.size(1), -1))
    rank_loss = F.cross_entropy(values[:, RANK_START:SUIT_START], ranks, reduction='none')
    suit_loss = F.cross_entropy(values[:, SUIT_START:BOX_START], suits, reduction='none')
    offsets = F.smooth_l1_loss(values[:, BOX_START:BOX_START+2].transpose(1, 2).sigmoid(), boxes[:, :, :2], reduction='none')
    sizes = F.smooth_l1_loss(values[:, BOX_START+2:].transpose(1, 2), boxes[:, :, 2:], reduction='none')
    box_loss = .8 * offsets.sum(2) + .25 * sizes.sum(2)
    return (center_loss + ((rank_loss + .85 * suit_loss + box_loss) * present).sum()) / positive_count


def to_model_input(images):
    return images.permute(0, 3, 1, 2).to(dtype=torch.float32, memory_format=torch.channels_last) / 255


@torch.inference_mode()
def validate(model, loader, threshold):
    model.eval()
    losses = []
    tp = fp = fn = exact = 0
    for index, (images, *target) in enumerate(loader):
        output = model(to_model_input(images))
        losses.append(float(criterion(output, *target)))
        for batch_index, prediction in enumerate(output.numpy()):
            sample = loader.dataset.examples[index * loader.batch_size + batch_index]
            expected = {obj['card'] for obj in sample['objects']}
            cards = unique_cards(decode_output(prediction, threshold))
            tp += len(expected & cards)
            fp += len(cards - expected)
            fn += len(expected - cards)
            exact += cards == expected
    return {
        'loss': float(np.mean(losses)),
        'precision': tp / max(1, tp + fp),
        'recall': tp / max(1, tp + fn),
        'f1': 2 * tp / max(1, 2 * tp + fp + fn),
        'exact_visible_set': exact / len(loader.dataset),
    }


def export(checkpoint, output, size):
    model = CardDetector()
    state = torch.load(checkpoint, map_location='cpu', weights_only=True)
    model.load_state_dict(state['model'])
    model.eval()
    sample = torch.zeros((1, 3, size, size))
    torch.onnx.export(model, sample, output, input_names=['image'], output_names=['predictions'], opset_version=17, dynamo=False)


def train(args):
    torch.manual_seed(args.seed)
    torch.set_num_threads(args.threads)
    torch.set_num_interop_threads(1)
    cv2.setNumThreads(1)
    training = DataLoader(Hands(args.train, args.size), batch_size=args.batch_size, shuffle=True,
                          num_workers=args.workers, persistent_workers=args.workers > 0)
    validation = DataLoader(Hands(args.val, args.size), batch_size=args.batch_size, shuffle=False)
    model = CardDetector().to(memory_format=torch.channels_last)
    optimizer = torch.optim.AdamW(model.parameters(), lr=.0025, weight_decay=1e-4)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=args.epochs, eta_min=.00035)
    args.output.mkdir(parents=True, exist_ok=True)
    start = time.monotonic()
    best = -1
    with (args.output / 'history.jsonl').open('w') as history:
        for epoch in range(1, args.epochs + 1):
            model.train()
            losses = []
            for batch, (images, *target) in enumerate(training, 1):
                optimizer.zero_grad(set_to_none=True)
                loss = criterion(model(to_model_input(images)), *target)
                loss.backward()
                torch.nn.utils.clip_grad_norm_(model.parameters(), 8)
                optimizer.step()
                losses.append(float(loss.detach()))
                if batch % 40 == 0:
                    print(f'epoch {epoch} batch {batch}/{len(training)} loss={np.mean(losses[-40:]):.3f}', flush=True)
            scheduler.step()
            measured = validate(model, validation, args.threshold)
            row = {'epoch': epoch, 'train_loss': float(np.mean(losses)), 'seconds': time.monotonic() - start, **measured}
            print(json.dumps(row), flush=True)
            history.write(json.dumps(row) + '\n')
            history.flush()
            if measured['f1'] > best:
                best = measured['f1']
                torch.save({'model': model.state_dict(), 'epoch': epoch, 'size': args.size}, args.output / 'best.pt')
    export(args.output / 'best.pt', args.output / 'cards.onnx', args.size)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('train', type=Path)
    parser.add_argument('val', type=Path)
    parser.add_argument('output', type=Path)
    parser.add_argument('--size', type=int, default=448)
    parser.add_argument('--epochs', type=int, default=8)
    parser.add_argument('--batch-size', type=int, default=12)
    parser.add_argument('--threads', type=int, default=4)
    parser.add_argument('--workers', type=int, default=0)
    parser.add_argument('--threshold', type=float, default=.27)
    parser.add_argument('--seed', type=int, default=42)
    train(parser.parse_args())


if __name__ == '__main__':
    main()
