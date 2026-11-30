"""Prepare two photographed full-face decks and locate their four printed indices."""

import argparse
import json
from pathlib import Path

import cv2
import numpy as np

from generate import CARDS, CARD_HEIGHT, CARD_WIDTH


POSITIONS = ('TL', 'TR', 'BR', 'BL')


def locate_index(face, alpha, suit, position):
    height, width = face.shape[:2]
    turned = position.startswith('B')
    right = position.endswith('R') != turned
    upright = cv2.rotate(face, cv2.ROTATE_180) if turned else face
    offset = width - 94 if right else 0
    roi = upright[:164, offset:offset + 94].astype(np.float32)
    ink = 255 - cv2.cvtColor(roi, cv2.COLOR_BGR2GRAY)
    if suit in 'HD':
        ink = .45 * ink + .55 * (roi[:, :, 2] - roi[:, :, 0])
    best_score = -2.
    best = None
    for scale in (.87, .92, .96, 1., 1.04, 1.08, 1.13):
        shape = cv2.resize(alpha, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)
        correlation = cv2.matchTemplate(ink, shape.astype(np.float32), cv2.TM_CCOEFF_NORMED)
        _, score, _, (x, y) = cv2.minMaxLoc(correlation)
        if score > best_score:
            h, w = shape.shape
            best = [(x + offset) / width, y / height, w / width, h / height, turned, round(score, 3)]
            best_score = score
    return best


def recover_damaged_corners(face, locations):
    """Copy the same card's diagonal printed duplicate over a washed-out or clipped corner."""
    height, width = face.shape[:2]
    yy, xx = np.ogrid[:height, :width]
    opposite_face = cv2.rotate(face, cv2.ROTATE_180)
    original = list(locations)
    for i, position in enumerate(POSITIONS):
        opposite = original[(i + 2) % 4]
        if original[i][-1] >= .76 or opposite[-1] < original[i][-1] + .075:
            continue
        locations[i] = [*opposite[:4], position.startswith('B'), opposite[-1]]
        from_x = xx if position.endswith('L') else width - 1 - xx
        from_y = yy if position.startswith('T') else height - 1 - yy
        # Feather the edge outside the printed index to preserve the original paper texture.
        weight = np.minimum(((130 - from_x) / 33).clip(0, 1), ((198 - from_y) / 36).clip(0, 1))[:, :, None]
        face = np.uint8(face * (1 - weight) + opposite_face * weight)
    return face


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('rectified', type=Path, help='old/ and new/ containing 400x570 photos CODE-ID.png')
    parser.add_argument('corners', type=Path, help='Selected 104 PNGs, unpacked next to sources.json')
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    regions = {}
    source = json.loads((args.corners / 'sources.json').read_text())
    for deck in ('old', 'new'):
        if {r['code'] for r in source[deck]} != set(CARDS) or len(source[deck]) != len(CARDS):
            raise ValueError(f'Incomplete {deck} deck')
        dest = args.output / deck
        dest.mkdir(parents=True, exist_ok=True)
        regions[deck] = {}
        for record in source[deck]:
            code = record['code']
            photo_id = Path(record['source_photo']).stem[-4:]
            face = cv2.imread(str(args.rectified / deck / f'{code}-{photo_id}.png'))
            icon = cv2.imread(str(args.corners / deck / f'{code}.png'), cv2.IMREAD_UNCHANGED)
            if face is None or face.shape[:2] != (570,400) or icon is None or icon.shape[2] != 4:
                raise ValueError(f'Invalid rectified face or corner: {deck}/{code}')
            mask = icon[:, :, 3]
            locations = [locate_index(face, mask, code[1], position) for position in POSITIONS]
            face = recover_damaged_corners(face, locations)
            regions[deck][code] = locations
            face = cv2.resize(face, (CARD_WIDTH, CARD_HEIGHT), interpolation=cv2.INTER_AREA)
            if not cv2.imwrite(str(dest/f'{code}.png'), mask):
                raise OSError(f'Could not write mask for {code}')
            if not cv2.imwrite(str(dest/f'{code}.jpg'), face, [cv2.IMWRITE_JPEG_QUALITY,96]):
                raise OSError(f'Could not write face for {code}')
    (args.output / 'regions.json').write_text(json.dumps(regions, separators=(',', ':')) + '\n')


if __name__ == '__main__':
    main()
