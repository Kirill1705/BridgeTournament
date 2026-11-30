"""Generate synthetic hands, using one complete deck per fan."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path

import cv2
import numpy as np

from generate import CARDS, CARD_WIDTH, CARD_HEIGHT, card_alpha, composite, visible
from generate_corners import background


SHAPE = np.float32(((0, 0), (CARD_WIDTH - 1, 0), (CARD_WIDTH - 1, CARD_HEIGHT - 1), (0, CARD_HEIGHT - 1)))
CLOCKWISE_FRACTION = .85


def index_points(mask, location):
    """Sample visible ink separately for the rank and suit, in full-card coordinates."""
    x, y, width, height, upside_down, _ = location
    h, w = mask.shape
    # The space between rank and suit is the sparsest row around their shared baseline.
    low, high = round(.50 * h), round(.72 * h)
    cut = low + np.argmin(np.count_nonzero(mask[low:high] > 80, axis=1))
    rows, cols = np.where(mask > 80)
    parts = []
    for keep in (rows < cut, rows >= cut):
        gx = (x + (cols[keep] + .5) / w * width) * CARD_WIDTH
        gy = (y + (rows[keep] + .5) / h * height) * CARD_HEIGHT
        pts = np.column_stack((gx, gy)).astype(np.float32)
        if upside_down:
            pts = (CARD_WIDTH - 1, CARD_HEIGHT - 1) - pts
        pts = pts.astype(np.float32)
        # Keep the four extremal samples as well as interior ink for occlusion testing.
        ends = [np.argmin(pts[:, 0]), np.argmax(pts[:, 0]), np.argmin(pts[:, 1]), np.argmax(pts[:, 1])]
        parts.append(np.concatenate((pts[::max(1, len(pts) // 130)], pts[ends])))
    return parts


def load_decks(assets):
    regions = json.loads((assets / 'regions.json').read_text())
    alpha = card_alpha()
    decks = {}
    for deck in ('old', 'new'):
        cards = {}
        if set(regions[deck]) != set(CARDS):
            raise ValueError(f'Expected all 52 faces from {deck}')
        for code in CARDS:
            face = cv2.imread(str(assets / deck / f'{code}.jpg'))
            mask = cv2.imread(str(assets / deck / f'{code}.png'), cv2.IMREAD_GRAYSCALE)
            if face is None or face.shape[:2] != alpha.shape or mask is None:
                raise ValueError(f'Missing or invalid face or index mask: {deck}/{code}')
            locations = regions[deck][code]
            if len(locations) != 4:
                raise ValueError(f'Expected four printed indices on {deck}/{code}')
            cards[code] = (np.dstack((face, alpha)), [index_points(mask, box) for box in locations])
        decks[deck] = cards
    return decks


def fan_placements(rng, count, clockwise, size, scale_multiplier=1.0):
    # Image y grows down: positive angles move an upward-facing top edge toward the right.
    # Paint from back to front, so the terminal card is the exposed one.
    sign = 1 if clockwise else -1
    start = rng.uniform(-31, 5)
    opening = rng.uniform(75, 111)
    angles = start + np.linspace(0, opening, count) + rng.uniform(-.8, .8, count)
    pivot = np.float32((CARD_WIDTH * rng.uniform(.28, .60), CARD_HEIGHT * rng.uniform(.71, .90)))
    step = rng.uniform(8, 17)
    along_arc = np.zeros(2, dtype=np.float32)
    points = []
    for angle in angles * sign:
        theta = np.deg2rad(angle)
        cs, sn = np.cos(theta), np.sin(theta)
        rotation = np.float32(((cs, sn), (-sn, cs)))
        offset = along_arc + rng.uniform(-2., 2., 2)
        along_arc = along_arc + sign * step * np.float32((cs, sn))
        points.append((SHAPE - pivot) @ rotation + offset)
    hull = np.concatenate(points)
    low = hull.min(axis=0)
    span = hull.max(axis=0) - low
    # Set scale in index pixels to match the typical small print in portrait phone photos.
    scale = min(rng.uniform(.69, 1.11) * size / 768, size * .91 / max(span)) * scale_multiplier
    origin = (size - span * scale) * rng.uniform(.18, .82, 2)
    border = np.float32(((0, 0), (size, 0), (size, size), (0, size)))
    bend = rng.uniform(0, .038)
    projection = cv2.getPerspectiveTransform(border, np.float32(border + rng.uniform(-bend, bend, (4, 2)) * size))
    return [cv2.getPerspectiveTransform(SHAPE, cv2.perspectiveTransform(np.float32((p - low) * scale + origin)[None], projection)[0])
            for p in points]


class FanDataset:
    def __init__(self, decks, photos, output, size, seed, min_corner_px, scale_range=None,
                 clockwise_fraction=CLOCKWISE_FRACTION):
        self.decks = decks
        self.photos = photos
        self.output = output
        self.size = size
        self.seed = seed
        self.min_corner_px = min_corner_px
        self.scale_range = scale_range
        self.clockwise_fraction = clockwise_fraction

    def render(self, rng, deck, hand, clockwise, real):
        size = self.size
        image = background(rng, size, self.photos, real)
        owners = np.zeros((size, size), dtype=np.uint8)
        tint = rng.uniform(.88, 1.12, size=(1, 1, 3)).astype(np.float32)
        scale_multiplier = rng.uniform(*self.scale_range) if self.scale_range is not None else 1.0
        parts = []
        transforms = fan_placements(rng, len(hand), clockwise, size, scale_multiplier)
        for i, (code, transform) in enumerate(zip(hand, transforms, strict=True), 1):
            surface, corners = self.decks[deck][code]
            composite(image, owners, surface, transform, i, tint)
            for corner in corners:
                projected = [cv2.perspectiveTransform(ink[None], transform)[0] for ink in corner]
                parts.append((i, code, projected))
        labels = []
        for owner, code, glyphs in parts:
            if min(visible(ink, owners, owner) for ink in glyphs) < .70:
                continue
            x, y, w, h = cv2.boundingRect(np.concatenate(glyphs))
            if max(w, h) < self.min_corner_px:
                # Resample the entire placement rather than leaving a visible symbol unlabelled.
                return None
            labels.append((code, x, y, w, h))
        if len({box[0] for box in labels}) < len(hand) - 2:
            return None
        return image, labels

    def draw(self, job):
        split, index = job
        rng = np.random.default_rng(np.random.SeedSequence([self.seed, split == 'val', index]))
        clockwise = rng.random() < self.clockwise_fraction
        deck = rng.choice(tuple(self.decks))
        real = rng.random() < .50
        count = int(rng.choice([9,10,11,12,13,14,15], p=[.015,.035,.055,.115,.65,.105,.025]))
        hand = rng.choice(CARDS, count, replace=False).tolist()
        for _ in range(80):
            rendered = self.render(rng, deck, hand, clockwise, real)
            if rendered is not None:
                break
        else:
            raise ValueError(f'Unable to place fan above minimum size in {job}')
        image, boxes = rendered
        if rng.random() < .10:
            image = cv2.cvtColor(cv2.cvtColor(image, cv2.COLOR_BGR2GRAY), cv2.COLOR_GRAY2BGR)
        if rng.random() < .30:
            image = cv2.GaussianBlur(image, (3,3), rng.uniform(.35, .85))
        filename = f'{index:05d}'
        path = Path('images', split, f'{filename}.jpg')
        if not cv2.imwrite(str(self.output / path), image, [cv2.IMWRITE_JPEG_QUALITY, int(rng.integers(78, 96))]):
            raise OSError(f'Could not write {path}')
        size = self.size
        lines = [f'{CARDS.index(c)} {(x+w/2)/size:.6f} {(y+h/2)/size:.6f} {w/size:.6f} {h/size:.6f}'
                 for c, x, y, w, h in boxes]
        (self.output / 'labels' / split / f'{filename}.txt').write_text('\n'.join(lines) + '\n')
        return {'image': path.as_posix(), 'cards': hand, 'visible_cards': sorted({b[0] for b in boxes}),
                'deck': str(deck), 'clockwise': clockwise, 'background': 'photo' if real else 'pattern'}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('assets', type=Path)
    parser.add_argument('backgrounds', type=Path)
    parser.add_argument('output', type=Path)
    parser.add_argument('--train', type=int, default=3200)
    parser.add_argument('--val', type=int, default=320)
    parser.add_argument('--size', type=int, default=768)
    parser.add_argument('--min-corner-px', type=int, default=32)
    parser.add_argument('--scale-range', type=float, nargs=2, metavar=('MIN', 'MAX'),
                        help='Range of per-image multipliers for reducing the usual fan scale')
    parser.add_argument('--seed', type=int, default=7031)
    parser.add_argument('--workers', type=int, default=4)
    args = parser.parse_args()
    if args.scale_range is not None and not 0 < args.scale_range[0] <= args.scale_range[1] <= 1:
        parser.error('--scale-range must satisfy 0 < MIN <= MAX <= 1')
    cv2.setNumThreads(1)
    photos = [cv2.imread(str(p)) for p in sorted(args.backgrounds.glob('*.jpg'))]
    if not photos or any(photo is None for photo in photos):
        raise ValueError('Expected clean background photographs')
    dataset = FanDataset(load_decks(args.assets), photos, args.output, args.size, args.seed,
                         args.min_corner_px, args.scale_range)
    jobs = []
    for split, count in (('train', args.train), ('val', args.val)):
        for kind in ('images', 'labels'):
            target = args.output / kind / split
            target.mkdir(exist_ok=True, parents=True)
            if any(int(p.stem) >= count for p in target.iterdir() if p.stem.isdigit()):
                raise ValueError(f'Output contains stale examples in {target}')
        jobs.extend((split, i) for i in range(count))
    (args.output / 'data.yaml').write_text('train: images/train\nval: images/val\nnames: ' + json.dumps(CARDS) + '\n')
    with ThreadPoolExecutor(args.workers) as pool, (args.output/'scenes.jsonl').open('w') as stream:
        for record in pool.map(dataset.draw, jobs):
            stream.write(json.dumps(record) + '\n')


if __name__ == '__main__':
    main()
