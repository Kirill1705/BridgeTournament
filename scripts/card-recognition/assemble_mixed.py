"""Assemble a balanced YOLO dataset from existing corner and fan generator outputs."""

import argparse
from collections import Counter
from hashlib import sha256
import json
from pathlib import Path
from tempfile import TemporaryDirectory


def class_names(root):
    for line in (root / 'data.yaml').read_text(encoding='utf-8').splitlines():
        if line.startswith('names:'):
            return json.loads(line.partition(':')[2])
    raise ValueError(f'Missing class names in {root}/data.yaml')


def assemble(sources, output, sizes, seed):
    names = class_names(sources['corners'])
    if len(set(names)) != 52 or names != class_names(sources['fans']):
        raise ValueError('Expected both datasets to use the same 52 card classes in the same order')
    if output.exists():
        raise FileExistsError(output)
    output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=output.parent) as temporary:
        staging = Path(temporary) / 'dataset'
        counts = {split: Counter() for split in sizes}
        seen_images = set()
        checksum = sha256()
        for split in sizes:
            for folder in ('images', 'labels'):
                (staging / folder / split).mkdir(parents=True)
        with (staging / 'scenes.jsonl').open('w', encoding='utf-8', newline='\n') as stream:
            for source, root in sources.items():
                records = [json.loads(line) for line in (root / 'scenes.jsonl').read_text(encoding='utf-8').splitlines()]
                for split, count in sizes.items():
                    prefix = f'images/{split}/'
                    candidates = [row for row in records if row['image'].startswith(prefix)]
                    filenames = {row['image'] for row in candidates}
                    if count <= 0 or len(filenames) != len(candidates) or len(candidates) < count:
                        raise ValueError(f'Cannot sample {count} distinct {source} {split} scenes')
                    # Hash sorting gives exactly the same selection on Windows and Linux.
                    candidates.sort(key=lambda row: sha256(f'{seed}/{source}/{row["image"]}'.encode()).digest())
                    for row in candidates[:count]:
                        original = Path(row['image'])
                        dest_name = f'{source}-{original.name}'
                        data = (root / original).read_bytes()
                        digest = sha256(data).hexdigest()
                        if digest in seen_images:
                            raise ValueError(f'Duplicate image content in {source}/{original}')
                        seen_images.add(digest)
                        label = (root / 'labels' / split / original.with_suffix('.txt').name).read_text(encoding='utf-8')
                        (staging / 'images' / split / dest_name).write_bytes(data)
                        (staging / 'labels' / split / Path(dest_name).with_suffix('.txt')).write_text(
                            label, encoding='utf-8', newline='\n')
                        row = dict(row, image=f'{prefix}{dest_name}', source=source, source_image=original.as_posix())
                        stream.write(json.dumps(row) + '\n')
                        checksum.update(f'{row["image"]} {digest} {sha256(label.encode()).hexdigest()}\n'.encode())
                        counts[split][source] += 1
        (staging / 'data.yaml').write_text('train: images/train\nval: images/val\nnames: ' + json.dumps(names) + '\n',
                                           encoding='utf-8', newline='\n')
        audit = {'seed': seed, 'counts': counts, 'unique_images': len(seen_images),
                 'image_and_label_sha256': checksum.hexdigest()}
        (staging / 'audit.json').write_text(json.dumps(audit, indent=2) + '\n', encoding='utf-8')
        staging.rename(output)
    return audit


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('corners', type=Path)
    parser.add_argument('fans', type=Path)
    parser.add_argument('output', type=Path)
    parser.add_argument('--train-per-source', type=int, default=1600)
    parser.add_argument('--val-per-source', type=int, default=160)
    parser.add_argument('--seed', type=int, default=42)
    args = parser.parse_args()
    audit = assemble({'corners': args.corners, 'fans': args.fans}, args.output,
                     {'train': args.train_per_source, 'val': args.val_per_source}, args.seed)
    print(json.dumps(audit, indent=2))


if __name__ == '__main__':
    main()
