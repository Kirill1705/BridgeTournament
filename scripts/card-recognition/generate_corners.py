#!/usr/bin/env python3
"""Build a YOLO dataset of scattered playing-card indices from corner PNGs."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path
from zipfile import ZipFile

import cv2
import numpy as np

from generate import CARDS


def isolate_glyphs(image, code):
    """Remove paper, neighboring pips and the illustration around each rank/suit pair."""
    height = 196
    width = round(image.shape[1] * height / image.shape[0])
    image = cv2.resize(image, (width, height), interpolation=cv2.INTER_CUBIC)
    paper = np.percentile(image, 85, axis=(0, 1))
    contrast = (paper - image).max(axis=2).clip(0)
    threshold = max(16., np.percentile(contrast, 96) * .28)
    binary = np.uint8(contrast > threshold)
    # Join worn strokes without changing the ink used to draw the output glyphs.
    joined = cv2.morphologyEx(binary, cv2.MORPH_CLOSE, np.ones((3, 3), np.uint8))
    _, components, stats, centers = cv2.connectedComponentsWithStats(joined)
    selected = []
    for is_rank, expected_y in ((True, .28), (False, .69)):
        options = []
        for index in range(1, len(stats)):
            x, y, w, h, area = stats[index]
            cx, cy = centers[index] / (width, height)
            if area < 34 or (cy < .52) != is_rank or not .13 < cx < .85:
                continue
            if w < 2 or not .11 < h / height < .65:
                continue
            score = abs(cx - .51) * .7 + abs(cy - expected_y) + .08 * (x == 0 or x + w == width)
            options.append((score, index))
        if not options:
            raise ValueError(f'Could not isolate the {"rank" if is_rank else "suit"} of {code}')
        options.sort()
        chosen = [options[0][1]]
        if is_rank and code[0] == 'T':
            # The narrow 1 and the 0 have roughly the same height and baseline.
            x, y, w, h, _ = stats[chosen[0]]
            for _, other in options[1:]:
                ox, oy, ow, oh, _ = stats[other]
                if abs((y + h) - (oy + oh)) < .17 * h and .65 < oh / h < 1.45:
                    chosen.append(other)
                    break
        selected.extend(chosen)
    mask = np.isin(components, selected).astype(np.uint8)
    region = cv2.dilate(mask, np.ones((3, 3), np.uint8))
    alpha = np.uint8(255 * (contrast / max(30., np.percentile(contrast[mask > 0], 80))).clip(0, 1)) * region
    if code[1] == 'C':
        # In these tight crops a central pip can touch the right leaf of the index.
        # The top/bottom lobes define the symmetry axis of the small club.
        _, suit_y, _, suit_h, _ = stats[selected[-1]]
        suit = alpha[suit_y:suit_y+suit_h]
        projection = (suit > 100).sum(axis=0)
        axis = np.median(np.flatnonzero(projection >= projection.max() * .94))
        left = np.flatnonzero(projection > 1)[0]
        suit[:,round(2*axis-left)+3:] = 0
    x, y, w, h = cv2.boundingRect(np.uint8(alpha>28))
    return np.pad(alpha[y:y+h, x:x+w], 1)


def load_sources(winsym, digital):
    sources = {name: {} for name in ('user-photos', 'catalogue', 'digital')}
    archives = [(digital, 'digital')]
    if winsym is not None:
        archives.insert(0, (winsym, None))
    for archive_path, source_name in archives:
        with ZipFile(archive_path) as archive:
            for member in sorted(archive.namelist()):
                filename = Path(member)
                if filename.suffix.lower() != '.png' or filename.stem not in CARDS:
                    continue
                source = source_name or filename.parent.name
                pixels = cv2.imdecode(np.frombuffer(archive.read(member), np.uint8), cv2.IMREAD_COLOR)
                sources[source][filename.stem] = isolate_glyphs(pixels, filename.stem)
    required = ('user-photos', 'digital') if winsym is not None else ('digital',)
    for source in required:
        if set(sources[source]) != set(CARDS):
            raise ValueError(f'{source} should contain all 52 classes')
    if winsym is not None and not sources['catalogue']:
        raise ValueError('The catalogue folder is empty')
    return sources


def load_photographed_decks(archive_path):
    sources = {'old': {}, 'new': {}}
    with ZipFile(archive_path) as archive:
        for member in sorted(archive.namelist()):
            filename = Path(member)
            deck = filename.parent.as_posix()
            code = filename.stem
            if deck not in sources or filename.suffix.lower() != '.png' or code not in CARDS:
                continue
            if code in sources[deck]:
                raise ValueError(f'Duplicate corner {member}')
            pixels = cv2.imdecode(np.frombuffer(archive.read(member), np.uint8), cv2.IMREAD_UNCHANGED)
            if pixels is None or pixels.ndim != 3 or pixels.shape[2] != 4:
                raise ValueError(f'Expected an RGBA corner in {member}')
            # These hand-reviewed cutouts already have rank and suit isolated in their alpha channel.
            alpha = pixels[:, :, 3]
            x, y, width, height = cv2.boundingRect(np.uint8(alpha > 0))
            if not width or alpha.min() != 0:
                raise ValueError(f'Expected isolated ink on a transparent background in {member}')
            sources[deck][code] = np.pad(alpha[y:y+height, x:x+width], 1)
    for deck, cards in sources.items():
        if set(cards) != set(CARDS):
            raise ValueError(f'{deck} should contain all 52 classes')
    return sources


def color(rng, low=0, high=256):
    return tuple(map(int, rng.integers(low, high, 3)))


def background(rng, size, photographs, real):
    if real:
        image = photographs[rng.integers(len(photographs))]
        edge = round(min(image.shape[:2]) * rng.uniform(.43, 1))
        top = rng.integers(image.shape[0] - edge + 1)
        left = rng.integers(image.shape[1] - edge + 1)
        image = cv2.resize(image[top:top+edge, left:left+edge], (size,size))
        if rng.random() < .5:
            image = cv2.flip(image, 1)
        return image
    tile = rng.integers(30, 226, (rng.integers(2, 7), rng.integers(2, 7), 3), np.uint8)
    image = cv2.resize(tile, (size,size), interpolation=cv2.INTER_CUBIC)
    tile_size = int(rng.integers(14, 103))
    pattern = np.full((tile_size, tile_size, 3), color(rng), np.uint8)
    kind = rng.integers(4)
    if kind == 0:
        pattern[:tile_size//2, :tile_size//2] = pattern[tile_size//2:, tile_size//2:] = color(rng)
    elif kind == 1:
        cv2.circle(pattern, (tile_size//2,tile_size//2), max(2,tile_size//4), color(rng), -1, cv2.LINE_AA)
    else:
        cv2.line(pattern, (0,0), (tile_size,tile_size), color(rng), int(rng.integers(1,8)), cv2.LINE_AA)
        if kind == 2:
            cv2.line(pattern, (tile_size,0), (0,tile_size), color(rng), int(rng.integers(1,6)), cv2.LINE_AA)
    repeats = 1 + size//tile_size
    tiled = np.tile(pattern, (repeats,repeats,1))[:size,:size]
    weight = rng.uniform(.15,.72)
    return cv2.addWeighted(image, 1-weight, tiled, weight, 0)


def corner_patch(rng, mask, target_height, angle, foreground, paper, bare, extended_paper=False,
                 min_corner_px=None):
    height, width = mask.shape
    target_width = max(6, round(width * target_height/height * rng.uniform(.8,1.22)))
    ink = cv2.resize(mask, (target_width, target_height), interpolation=cv2.INTER_AREA)
    if extended_paper:
        top, right, bottom, left = np.maximum(2, np.int32(target_height * rng.uniform(.045,.22,4)))
        if not bare and rng.random() < .72:
            right += round(target_height * rng.uniform(.1,.85))
            bottom += round(target_height * rng.uniform(.1,.4))
    else:
        margin = max(2, round(target_height * .06))
        top = right = bottom = left = margin
    ink = cv2.copyMakeBorder(ink, top,bottom,left,right,cv2.BORDER_CONSTANT, value=0)
    h, w = ink.shape
    alpha = ink if bare else np.full_like(ink, 255)
    if not bare:
        radius = min(top,left,max(1,round(target_height*.10)))
        alpha[:radius,:radius] = 0
        cv2.circle(alpha,(radius,radius),radius,255,-1,cv2.LINE_AA)
    pixels = np.full((h,w,3), foreground, np.uint8) if bare else np.uint8(
        np.asarray(paper)[None,None,:] + (np.asarray(foreground) - paper)[None,None,:] * (ink[:,:,None] / 255))
    center = ((w-1)/2,(h-1)/2)
    matrix = cv2.getRotationMatrix2D(center, angle, 1)
    matrix[0,1] += rng.uniform(-.11,.11)
    matrix[1,0] += rng.uniform(-.07,.07)
    frame = np.float32(((0,0),(w,0),(w,h),(0,h)))
    warped = cv2.transform(frame[None], matrix)[0]
    start = np.floor(warped.min(axis=0)).astype(int)
    end = np.ceil(warped.max(axis=0)).astype(int)
    matrix[:,2] -= start
    dimensions = tuple(map(int,end-start))
    transformed = cv2.warpAffine(ink, matrix, dimensions)
    bounds = cv2.boundingRect(np.uint8(transformed > 34))
    if min_corner_px is not None:
        while max(bounds[2:]) < min_corner_px:
            span = max(bounds[2:])
            if not span:
                raise ValueError('The transformed corner is empty')
            factor = (min_corner_px + 1) / span
            matrix *= factor
            dimensions = tuple(int(np.ceil(value * factor)) for value in dimensions)
            transformed = cv2.warpAffine(ink, matrix, dimensions)
            bounds = cv2.boundingRect(np.uint8(transformed > 34))
    # Warp premultiplied color to preserve anti-aliased boundaries.
    premultiplied = np.uint8(pixels.astype(np.uint16)*alpha[:,:,None]//255)
    rgb = cv2.warpAffine(premultiplied,matrix,dimensions)
    opacity = cv2.warpAffine(alpha,matrix,dimensions)
    return rgb, opacity, bounds


def overlaps(rect, other):
    return rect[0]<other[2] and rect[2]>other[0] and rect[1]<other[3] and rect[3]>other[1]


def sprite_color(rng, code, source):
    if code[1] == 'C' and source!='digital':
        base = np.repeat(rng.integers(44,119),3)
    elif code[1] in 'SC':
        base = np.repeat(rng.integers(4,51),3)
    elif code[1]=='D' and source!='digital':
        base = np.array((rng.integers(15,80),rng.integers(82,150),rng.integers(184,240)))
    else:
        base = np.array((rng.integers(18,98),rng.integers(17,87),rng.integers(157,232)))
    return (base+rng.integers(-8,9,3)).clip(0,255)


class Dataset:
    def __init__(self, sources, photographs, output, size, seed, extended_paper=False,
                 min_corner_px=None, scale_range=None):
        self.sources = sources
        self.photographs = photographs
        self.output = output
        self.size = size
        self.seed = seed
        self.extended_paper = extended_paper
        self.min_corner_px = min_corner_px
        self.scale_range = scale_range

    def draw(self, task):
        split, index = task
        rng = np.random.default_rng(np.random.SeedSequence([self.seed, split=='val', index]))
        real = rng.random()<.54
        frame = background(rng,self.size,self.photographs,real)
        # Blank light regions on arbitrary backgrounds resemble nearby paper in a real hand.
        if rng.random()<.48:
            for _ in range(rng.integers(1,5)):
                center = tuple(rng.uniform(0,self.size,2))
                sides = tuple(rng.uniform(.22,.95,2)*self.size)
                polygon = cv2.boxPoints((center, sides, rng.uniform(-90,90))).astype(np.int32)
                cv2.fillConvexPoly(frame, polygon, color(rng,178,249), cv2.LINE_AA)
        unique_count = rng.choice([9,10,11,12,13,14,15],p=[.015,.035,.055,.115,.65,.105,.025])
        indices = rng.choice(len(CARDS), unique_count, replace=False)
        boxes = []
        occupied = []
        origins = []
        angle = rng.uniform(-55,55)
        scale = rng.uniform(.044,.082)*self.size
        if self.scale_range is not None:
            scale *= rng.uniform(*self.scale_range)
        minimum = .026 * self.size if self.min_corner_px is None else self.min_corner_px
        if 'old' in self.sources:
            deck = 'old' if rng.random() < .5 else 'new'
        else:
            deck = 'user-photos' if self.sources['user-photos'] and rng.random() >= .35 else 'digital'
        monochrome = rng.random()<.10
        for cls in indices:
            code = CARDS[cls]
            source = 'catalogue' if deck=='user-photos' and code in self.sources['catalogue'] and rng.random()<.38 else deck
            ink = self.sources[source][code]
            foreground = sprite_color(rng,code,source)
            tone = rng.uniform(170,250)
            paper = np.clip(tone+rng.normal(0,6,3),0,255)
            copies = rng.choice([1,2,3,4],p=[.87,.09,.025,.015])
            for _ in range(copies):
                size = round(np.clip(scale*rng.uniform(.52,1.36), minimum, .11*self.size))
                degrees = angle + rng.uniform(-55,55) + (180 if rng.random()<.13 else 0)
                bare = rng.random()<.14
                rgb, alpha, (x, y, w, h) = corner_patch(
                    rng, ink, size, degrees, foreground, paper, bare, self.extended_paper,
                    self.min_corner_px,
                )
                ph,pw = alpha.shape
                # Never paste over a labelled index. Let the paper margins overlap.
                for attempt in range(140):
                    px = int(rng.integers(0,self.size-pw+1))
                    py = int(rng.integers(0,self.size-ph+1))
                    rect = (px,py,px+pw,py+ph)
                    if not any(overlaps(rect,other) for other in occupied):
                        break
                else:
                    raise RuntimeError(f'Could not place {code} on {split} image {index}')
                view = frame[py:py+ph,px:px+pw]
                view[:] = rgb + np.uint8(view.astype(np.uint16)*(255-alpha[:,:,None])//255)
                occupied.append((px+x,py+y,px+x+w,py+y+h))
                boxes.append((int(cls), (px+x+w/2)/self.size, (py+y+h/2)/self.size, w/self.size, h/self.size))
                origins.append(source)
        if monochrome:
            frame = cv2.cvtColor(cv2.cvtColor(frame,cv2.COLOR_BGR2GRAY),cv2.COLOR_GRAY2BGR)
        frame = cv2.convertScaleAbs(frame, alpha=rng.uniform(.85,1.08), beta=rng.uniform(-9,10))
        if rng.random()<.19:
            frame = cv2.GaussianBlur(frame,(3,3),rng.uniform(.36,.83))
        stem = f'{index:05}'
        path = self.output/'images'/split/(stem+'.jpg')
        if not cv2.imwrite(str(path),frame,[cv2.IMWRITE_JPEG_QUALITY,int(rng.integers(77,96))]):
            raise OSError(f'Could not write {path}')
        lines = [f'{cls} {cx:.6f} {cy:.6f} {w:.6f} {h:.6f}' for cls,cx,cy,w,h in boxes]
        (self.output/'labels'/split/(stem+'.txt')).write_text('\n'.join(lines)+'\n')
        return {'image': f'images/{split}/{stem}.jpg', 'cards': [CARDS[i] for i in indices],
                'corner_sources': origins, 'background': 'photo' if real else 'pattern'}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('winsym_zip', type=Path, nargs='?',
                        help='Optional WINSYM source archive. Omit to use only the digital deck.')
    parser.add_argument('deck_zip',type=Path,help='Digital deck archive or, with --photographed-decks, photographed corner archive')
    parser.add_argument('backgrounds',type=Path)
    parser.add_argument('output',type=Path)
    parser.add_argument('--train',type=int,default=3200)
    parser.add_argument('--val',type=int,default=320)
    parser.add_argument('--size',type=int,default=768)
    parser.add_argument('--seed',type=int,default=7031)
    parser.add_argument('--workers',type=int,default=4)
    parser.add_argument('--photographed-decks', action='store_true',
                        help='Use only the 52 transparent PNG indices each in old/ and new/ of the supplied archive')
    parser.add_argument('--min-corner-px', type=int,
                        help='Minimum template height and longest side of the rendered glyph box')
    parser.add_argument('--scale-range', type=float, nargs=2, metavar=('MIN', 'MAX'),
                        help='Range of per-image multipliers for reducing the usual corner scale')
    parser.add_argument('--extended-paper', action='store_true',
                        help='Reproduce the original experiment with wide paper margins')
    args = parser.parse_args()
    if args.min_corner_px is not None and not 1 <= args.min_corner_px <= int(.11 * args.size):
        parser.error('--min-corner-px must be at least 1 and at most 11 percent of --size')
    if args.scale_range is not None and not 0 < args.scale_range[0] <= args.scale_range[1] <= 1:
        parser.error('--scale-range must satisfy 0 < MIN <= MAX <= 1')
    if args.photographed_decks and args.winsym_zip is not None:
        parser.error('--photographed-decks takes a single archive of photographed indices')
    cv2.setNumThreads(1)
    sources = load_photographed_decks(args.deck_zip) if args.photographed_decks else load_sources(args.winsym_zip,args.deck_zip)
    photos = [cv2.imread(str(path)) for path in sorted(args.backgrounds.glob('*.jpg'))]
    if not photos or any(photo is None for photo in photos):
        raise ValueError('Expected background JPEG photos in the supplied directory')
    dataset = Dataset(sources, photos, args.output, args.size, args.seed, args.extended_paper,
                      args.min_corner_px, args.scale_range)
    for split,count in [('train',args.train),('val',args.val)]:
        for kind in ('images','labels'):
            target = args.output/kind/split
            target.mkdir(exist_ok=True,parents=True)
            if any(int(path.stem)>=count for path in target.glob('*') if path.stem.isdigit()):
                raise ValueError(f'Output has stale examples outside requested range: {target}')
    (args.output/'data.yaml').write_text('train: images/train\nval: images/val\nnames: '+json.dumps(CARDS)+'\n')
    tasks = [(split,i) for split,count in [('val',args.val),('train',args.train)] for i in range(count)]
    # Threads are deterministic because each scene uses its own independent RNG seed.
    with ThreadPoolExecutor(max_workers=args.workers) as workers, (args.output/'scenes.jsonl').open('w') as stream:
        for row in workers.map(dataset.draw,tasks):
            stream.write(json.dumps(row)+'\n')


if __name__=='__main__':
    main()
