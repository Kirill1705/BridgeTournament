"""Train a 52-class corner detector and export its best synthetic-validation checkpoint."""

import argparse
import json
import os
from pathlib import Path
import time


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('dataset', type=Path, help='YOLO dataset YAML')
    parser.add_argument('output', type=Path, help='New run directory')
    parser.add_argument('--weights', default='yolo11s.pt', help='COCO-pretrained weights')
    parser.add_argument('--epochs', type=int, default=40)
    parser.add_argument('--batch', type=int, default=16)
    parser.add_argument('--size', type=int, default=768)
    parser.add_argument('--workers', type=int, default=2)
    args = parser.parse_args()
    dataset = args.dataset.resolve(strict=True)
    output = args.output.resolve()
    if output.exists():
        raise FileExistsError(f'Training output already exists: {output}')

    os.environ.setdefault('YOLO_CONFIG_DIR', str(output.parent / 'ultralytics-config'))
    os.environ.setdefault('YOLO_AUTOINSTALL', 'false')
    os.environ.setdefault('MPLBACKEND', 'Agg')
    import torch
    from ultralytics import YOLO, settings

    if not torch.cuda.is_available():
        raise RuntimeError('CUDA device is unavailable')
    torch.set_num_threads(8)
    disabled = ('sync', 'tensorboard', 'wandb', 'comet', 'mlflow', 'clearml', 'neptune', 'dvc', 'raytune', 'hub')
    settings.update({key: False for key in disabled if key in settings})
    model = YOLO(args.weights)
    started = time.monotonic()
    result = model.train(
        data=str(dataset), project=str(output.parent), name=output.name, exist_ok=True,
        epochs=args.epochs, patience=12, imgsz=args.size, batch=args.batch, device=0,
        workers=args.workers, amp=True, seed=42,
        fliplr=0.0, flipud=0.0, degrees=7.0, translate=0.04, scale=0.15,
        hsv_h=0.007, hsv_s=0.22, hsv_v=0.2, mosaic=0.12, close_mosaic=8,
        plots=True, verbose=False,
    )
    elapsed = round(time.monotonic() - started, 1)
    run = Path(result.save_dir)
    best = YOLO(str(run / 'weights' / 'best.pt'))
    best.export(format='onnx', imgsz=args.size, batch=1, dynamic=False, nms=False,
                opset=17, simplify=False, device='cpu')
    meta = {
        'initial_weights': Path(args.weights).name,
        'parameters': sum(parameter.numel() for parameter in best.model.parameters()),
        'imgsz': args.size, 'batch': args.batch, 'max_epochs': args.epochs,
        'gpu': torch.cuda.get_device_name(0), 'training_seconds': elapsed,
    }
    (run / 'training-meta.json').write_text(json.dumps(meta, indent=2) + '\n', encoding='utf-8')


if __name__ == '__main__':
    main()
