#!/usr/bin/env python3
"""Cut the photographed deck and generate labelled hands from the resulting PNGs."""

import argparse
import json
from io import BytesIO
from pathlib import Path
from zipfile import ZipFile

import cv2
import numpy as np
from PIL import Image, ImageOps


RANKS = '23456789TJQKA'
SUITS = 'SHDC'
CARDS = tuple(rank + suit for suit in SUITS for rank in RANKS)
CARD_WIDTH = 240
CARD_HEIGHT = 336
DECK_GROUPS = (
    'KD', 'QD', '2D', '6D', '7H', '9H', '2H', 'KH 7C 8D', 'JC 8C 9C',
    '3D 5S 5H', '2C TS TD', 'KS AS 5D', '9D QS AD', 'JH TC KC',
    'TH 8H 6H', 'QH 3H 5C', 'AC 9S 8S', '7D 7S 6S', '3C JD 4S',
    'AH QC JS', '4D 4H 6C', '3S 4C 2S',
)
RAW_DIR = 'cards/raw_cards/'
PARTS = (
    # Rank and suit regions in the four printed corners of the club deck.
    ((.036, .036, .180, .145), (.047, .137, .164, .215)),
    ((.820, .036, .964, .145), (.836, .137, .953, .215)),
    ((.036, .855, .180, .964), (.047, .785, .164, .863)),
    ((.820, .855, .964, .964), (.836, .785, .953, .863)),
)


def read_photo(archive, name):
    with Image.open(BytesIO(archive.read(name))) as image:
        rgb = np.asarray(ImageOps.exif_transpose(image).convert('RGB'))
    return cv2.cvtColor(rgb, cv2.COLOR_RGB2BGR)


def card_strip(photo):
    height, width = photo.shape[:2]
    if width > height:
        return cv2.rotate(photo[:, :round(width * .38)], cv2.ROTATE_90_COUNTERCLOCKWISE)
    return photo[:round(height * .38)]


def card_corners(photo, count):
    scale = 1000 / photo.shape[1]
    reduced = cv2.resize(photo, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)
    hsv = cv2.cvtColor(reduced, cv2.COLOR_BGR2HSV)
    gray = cv2.cvtColor(reduced, cv2.COLOR_BGR2GRAY)
    masks = [cv2.inRange(hsv, (0, 0, value), (180, saturation, 255))
             for value, saturation in ((145, 45), (162, 48), (175, 55), (192, 60))]
    edges = cv2.Canny(cv2.GaussianBlur(gray, (5, 5), 1), 24, 70)
    masks.append(edges)
    kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (7, 7))
    candidates = []
    for mask in masks:
        closed = cv2.morphologyEx(mask, cv2.MORPH_CLOSE, kernel)
        contours, _ = cv2.findContours(closed, cv2.RETR_LIST, cv2.CHAIN_APPROX_SIMPLE)
        for contour in contours:
            area = cv2.contourArea(contour)
            if not 15000 < area < 125000:
                continue
            center, (width, height), angle = cv2.minAreaRect(contour)
            ratio = min(width, height) / max(width, height)
            fill = area / (width * height)
            if not .56 <= ratio <= .83 or fill < .82:
                continue
            hull = cv2.convexHull(contour)
            quad = cv2.approxPolyDP(hull, .023 * cv2.arcLength(hull, True), True)
            points = quad[:, 0].astype(np.float32) if len(quad) == 4 else cv2.boxPoints((center, (width, height), angle))
            left = points[np.argsort(points[:, 0])[:2]]
            right = points[np.argsort(points[:, 0])[2:]]
            top_left, bottom_left = left[np.argsort(left[:, 1])]
            top_right, bottom_right = right[np.argsort(right[:, 1])]
            corners = np.array((top_left, top_right, bottom_right, bottom_left), dtype=np.float32)
            score = fill - abs(ratio - .711) * 1.7
            candidates.append((score, center, corners))
    selected = []
    for _, center, corners in sorted(candidates, key=lambda item: item[0], reverse=True):
        if all(abs(center[0] - other[0][0]) > 105 for other in selected):
            selected.append((center, corners))
        if len(selected) == count:
            break
    if len(selected) != count:
        raise ValueError(f'found {len(selected)} cards, expected {count}')
    return [corners / scale for _, corners in sorted(selected, key=lambda item: item[0][0])]


def card_alpha():
    width, height, radius = CARD_WIDTH, CARD_HEIGHT, 10
    mask = np.zeros((height, width), np.uint8)
    cv2.rectangle(mask, (radius, 1), (width - radius - 1, height - 2), 255, -1)
    cv2.rectangle(mask, (1, radius), (width - 2, height - radius - 1), 255, -1)
    for x in (radius, width - radius - 1):
        for y in (radius, height - radius - 1):
            cv2.circle(mask, (x, y), radius - 1, 255, -1, cv2.LINE_AA)
    return mask


def prepare(archive_path, destination):
    cards_dir = destination / 'deck'
    backgrounds_dir = destination / 'backgrounds'
    cards_dir.mkdir(parents=True, exist_ok=True)
    backgrounds_dir.mkdir(parents=True, exist_ok=True)
    alpha = card_alpha()
    target = np.float32(((0, 0), (CARD_WIDTH - 1, 0), (CARD_WIDTH - 1, CARD_HEIGHT - 1), (0, CARD_HEIGHT - 1)))
    with ZipFile(archive_path) as archive:
        for primary, names in enumerate(DECK_GROUPS, 3574):
            codes = names.split()
            for copy, photo_id in enumerate((primary, 7191 - primary)):
                photo = card_strip(read_photo(archive, f'{RAW_DIR}{photo_id}.jpg'))
                try:
                    outlines = card_corners(photo, len(codes))
                except ValueError as error:
                    if copy == 0:
                        raise ValueError(f'{photo_id}.jpg: {error}') from error
                    print(f'Skipped alternate {photo_id}.jpg: {error}')
                    continue
                for code, corners in zip(codes, outlines, strict=True):
                    transform = cv2.getPerspectiveTransform(corners, target)
                    card = cv2.warpPerspective(photo, transform, (CARD_WIDTH, CARD_HEIGHT))
                    cv2.imwrite(str(cards_dir / f'{code}-{copy}.png'), np.dstack((card, alpha)))
        for name in sorted(archive.namelist()):
            if name.startswith(f'{RAW_DIR}backgrounds/') and name.lower().endswith('.jpg'):
                photo = read_photo(archive, name)
                factor = min(1, 1100 / max(photo.shape[:2]))
                photo = cv2.resize(photo, None, fx=factor, fy=factor, interpolation=cv2.INTER_AREA)
                cv2.imwrite(str(backgrounds_dir / Path(name).name), photo)
    print(f'{len(CARDS)} classes, {len(list(cards_dir.glob("*.png")))} card images')


def corner_regions(card):
    hsv = cv2.cvtColor(card[:, :, :3], cv2.COLOR_BGR2HSV)
    ink_mask = ((hsv[:, :, 2] < 165) | (hsv[:, :, 1] > 72)) & (card[:, :, 3] > 250)
    regions = []
    for corner in PARTS:
        glyphs = []
        for x1, y1, x2, y2 in corner:
            x1, x2 = round(x1 * CARD_WIDTH), round(x2 * CARD_WIDTH)
            y1, y2 = round(y1 * CARD_HEIGHT), round(y2 * CARD_HEIGHT)
            points = cv2.findNonZero(ink_mask[y1:y2, x1:x2].astype(np.uint8))
            if points is None or len(points) < 12:
                points = np.float32(((x1, y1), (x2 - 1, y2 - 1)))
            else:
                points = points.reshape(-1, 2).astype(np.float32) + (x1, y1)
                points = points[::max(1, len(points) // 120)].astype(np.float32)
            glyphs.append(points)
        regions.append(glyphs)
    return regions


class Generator:
    def __init__(self, assets):
        self.cards = {}
        for code in CARDS:
            self.cards[code] = []
            for path in sorted((assets / 'deck').glob(f'{code}-*.png')):
                card = cv2.imread(str(path), cv2.IMREAD_UNCHANGED)
                self.cards[code].append((card, corner_regions(card)))
            if not self.cards[code]:
                raise ValueError(f'Missing {code} in {assets / "deck"}')
        self.backgrounds = [cv2.imread(str(path)) for path in sorted((assets / 'backgrounds').glob('*.jpg'))]

    def background(self, rng, width, height):
        if self.backgrounds and rng.random() < .68:
            image = self.backgrounds[rng.integers(len(self.backgrounds))]
            if rng.random() < .5:
                image = cv2.flip(image, 1)
            max_factor = min(image.shape[1] / width, image.shape[0] / height)
            factor = max_factor * rng.uniform(.54, 1)
            w, h = round(width * factor), round(height * factor)
            x = rng.integers(image.shape[1] - w + 1)
            y = rng.integers(image.shape[0] - h + 1)
            canvas = cv2.resize(image[y:y+h, x:x+w], (width, height), interpolation=cv2.INTER_LINEAR)
            if rng.random() < .5:
                canvas = cv2.GaussianBlur(canvas, (7, 7), 1.65)
            return canvas
        base = rng.integers(30, 221, size=(1, 1, 3))
        texture = rng.normal(0, rng.uniform(3, 29), (9, 9)).astype(np.float32)
        texture = cv2.resize(texture, (width, height), interpolation=cv2.INTER_CUBIC)
        return np.clip(base + texture[:, :, None], 0, 255).astype(np.uint8)

    def scene(self, rng, width, height, count=13, layout='fan', preview=False):
        canvas = self.background(rng, width, height)
        owners = np.zeros((height, width), dtype=np.uint8)
        labels = []
        indices = rng.choice(len(CARDS), count, replace=False)
        codes = [CARDS[index] for index in indices]
        if count:
            transforms = placements(rng, width, height, count, layout, preview)
            tint = rng.uniform(.80, 1.16, size=(1, 1, 3)).astype(np.float32)
            for index, (code, transform) in enumerate(zip(codes, transforms, strict=True), 1):
                choices = self.cards[code]
                texture, regions = choices[rng.integers(len(choices))]
                composite(canvas, owners, texture, transform, index, tint)
                for rank, suit in regions:
                    glyphs = [cv2.perspectiveTransform(part[None], transform)[0] for part in (rank, suit)]
                    labels.append((index, code, glyphs))
        if not preview and layout == 'fan' and count > 8 and rng.random() < .16:
            # A partial occlusion near the grip leaves realistic incomplete training hands.
            x = round(width * rng.uniform(.35, .66))
            y = round(height * rng.uniform(.53, .69))
            axis = (round(width * rng.uniform(.05, .14)), round(height * rng.uniform(.025, .075)))
            color = tuple(float(v) for v in (rng.integers(70, 180), rng.integers(100, 200), rng.integers(140, 235)))
            angle = float(rng.uniform(-50, 12))
            cv2.ellipse(canvas, (x, y), axis, angle, 0, 360, color, -1, cv2.LINE_AA)
            cv2.ellipse(owners, (x, y), axis, angle, 0, 360, 0, -1)
        objects = []
        for owner, code, glyphs in labels:
            if not all(visible(part, owners, owner) >= .87 for part in glyphs):
                continue
            x, y, w, h = cv2.boundingRect(np.concatenate(glyphs))
            if min(w, h) >= 4:
                objects.append({'card': code, 'box': [x, y, w, h]})
        if not preview:
            if rng.random() < .30:
                canvas = cv2.GaussianBlur(canvas, (3, 3), rng.uniform(.35, .95))
            if rng.random() < .28:
                _, packed = cv2.imencode('.jpg', canvas, [cv2.IMWRITE_JPEG_QUALITY, int(rng.integers(53, 91))])
                canvas = cv2.imdecode(packed, cv2.IMREAD_COLOR)
        return canvas, objects, codes


def placements(rng, width, height, count, layout, preview):
    shape = np.float32(((0, 0), (CARD_WIDTH - 1, 0), (CARD_WIDTH - 1, CARD_HEIGHT - 1), (0, CARD_HEIGHT - 1)))
    if layout == 'fan':
        start = rng.uniform(-29, -7)
        step = rng.uniform(7.4, 10.6)
        if preview:
            start, step = -27, 10.3
        pivot = np.float32((CARD_WIDTH * rng.uniform(.34, .71), CARD_HEIGHT * rng.uniform(.83, .99)))
        points = []
        for index in range(count):
            angle = np.deg2rad(start + index * step + rng.uniform(-1.6, 1.6))
            co, si = np.cos(angle), np.sin(angle)
            rotation = np.array(((co, si), (-si, co)), np.float32)
            offset = np.array((index * rng.uniform(0, 3.1), rng.uniform(-7, 7)))
            points.append((shape - pivot) @ rotation + offset)
    else:
        cols = count if layout == 'row' else (count + 1) // 2
        spacing = rng.uniform(.24, .76) * CARD_WIDTH
        points = []
        for index in range(count):
            angle = np.deg2rad(rng.uniform(-11, 11))
            co, si = np.cos(angle), np.sin(angle)
            rotation = np.array(((co, si), (-si, co)), np.float32)
            offset = np.array(((index % cols) * spacing, index // cols * CARD_HEIGHT * .68 + rng.uniform(-22, 22)))
            points.append(shape @ rotation + offset)
    if rng.random() < .40 and not preview:
        angle = rng.uniform(-.72, .72)
        rotation = np.array(((np.cos(angle), np.sin(angle)), (-np.sin(angle), np.cos(angle))))
        points = [part @ rotation for part in points]
    hull = np.concatenate(points)
    low = hull.min(axis=0)
    span = hull.max(axis=0) - low
    fill = rng.uniform(.56, .94) if not preview else .86
    factor = min(width / span[0], height / span[1]) * fill
    origin = (np.float32((width, height)) - span * factor) * rng.uniform(.21, .79, size=2)
    frame = np.float32(((0, 0), (width, 0), (width, height), (0, height)))
    bend = .016 if preview else rng.uniform(0, .061)
    warped_frame = (frame + rng.uniform(-bend, bend, size=(4, 2)) * (width, height)).astype(np.float32)
    projection = cv2.getPerspectiveTransform(frame, warped_frame)
    result = []
    for part in points:
        target = ((part - low) * factor + origin).astype(np.float32)
        dst = cv2.perspectiveTransform(target[None], projection)[0]
        result.append(cv2.getPerspectiveTransform(shape, dst))
    return result


def composite(canvas, owners, texture, transform, card_id, tint):
    height, width = canvas.shape[:2]
    frame = np.float32(((0, 0), (CARD_WIDTH - 1, 0), (CARD_WIDTH - 1, CARD_HEIGHT - 1), (0, CARD_HEIGHT - 1)))
    region = cv2.perspectiveTransform(frame[None], transform)[0]
    x, y, w, h = cv2.boundingRect(region)
    padding = max(4, min(width, height) // 62)
    x0, y0 = max(0, x - padding), max(0, y - padding)
    x1, y1 = min(width, x + w + padding), min(height, y + h + padding)
    if x1 <= x0 or y1 <= y0:
        return
    shift = np.float64(((1, 0, -x0), (0, 1, -y0), (0, 0, 1)))
    patch = cv2.warpPerspective(texture, shift @ transform, (x1 - x0, y1 - y0))
    alpha = patch[:, :, 3].astype(np.float32) * (1 / 255)
    shadow = cv2.GaussianBlur(alpha, (0, 0), padding / 2.7) * .27
    base = canvas[y0:y1, x0:x1]
    base[:] = np.clip(base * ((1 - shadow) * (1 - alpha))[:, :, None] + patch[:, :, :3] * tint * alpha[:, :, None], 0, 255)
    owners[y0:y1, x0:x1][alpha > .52] = card_id


def visible(glyph, owners, card_id):
    height, width = owners.shape
    x, y = np.rint(glyph).astype(np.int32).T
    inside = (x >= 0) & (y >= 0) & (x < width) & (y < height)
    return np.count_nonzero(owners[y[inside], x[inside]] == card_id) / len(glyph)


def generate(assets, output, count, size, seed, preview):
    generator = Generator(assets)
    rng = np.random.default_rng(seed)
    output.mkdir(parents=True, exist_ok=True)
    with (output / 'labels.jsonl').open('w') as labels:
        for index in range(count):
            if preview:
                for _ in range(80):
                    photo, objects, hand = generator.scene(rng, size, round(size * .80), preview=True)
                    if len({obj['card'] for obj in objects}) == 13:
                        break
                else:
                    raise RuntimeError('Could not generate a readable preview')
            else:
                layout = rng.choice(('fan', 'row', 'rows'), p=(.85, .10, .05))
                size_of_hand = 13 if rng.random() < .78 else int(rng.integers(0, 16))
                photo, objects, hand = generator.scene(rng, size, size, size_of_hand, layout)
            name = f'{"fan" if preview else "scene"}-{index + 1:05d}.jpg'
            cv2.imwrite(str(output / name), photo, [cv2.IMWRITE_JPEG_QUALITY, 94 if preview else 88])
            labels.write(json.dumps({'image': name, 'objects': objects, 'hand': hand}) + '\n')


def main():
    cv2.setNumThreads(1)
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    extract = commands.add_parser('prepare')
    extract.add_argument('archive', type=Path)
    extract.add_argument('assets', type=Path)
    render = commands.add_parser('generate')
    render.add_argument('assets', type=Path)
    render.add_argument('output', type=Path)
    render.add_argument('--count', type=int, default=2000)
    render.add_argument('--size', type=int, default=448)
    render.add_argument('--seed', type=int, default=42)
    render.add_argument('--preview', action='store_true')
    args = parser.parse_args()
    if args.command == 'prepare':
        prepare(args.archive, args.assets)
    else:
        generate(args.assets, args.output, args.count, args.size, args.seed, args.preview)


if __name__ == '__main__':
    main()
