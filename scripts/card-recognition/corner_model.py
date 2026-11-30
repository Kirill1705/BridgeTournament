"""Shared ONNX inference for the 52-class card-corner models."""

import ast

import cv2
import numpy as np
import onnxruntime as ort

from generate import CARDS


MIN_DETECTION_SCORE = .08


def make_session(model, threads, *, reuse_buffers=True):
    options = ort.SessionOptions()
    options.intra_op_num_threads = threads
    options.inter_op_num_threads = 1
    options.enable_cpu_mem_arena = reuse_buffers
    options.enable_mem_pattern = reuse_buffers
    session = ort.InferenceSession(str(model), sess_options=options, providers=['CPUExecutionProvider'])
    return session, session.get_inputs()[0].shape[-1]


class YoloDetector:
    def __init__(self, path, threads, *, reuse_buffers=True):
        self.session, self.size = make_session(path, threads, reuse_buffers=reuse_buffers)
        self.input = self.session.get_inputs()[0]
        names = ast.literal_eval(self.session.get_modelmeta().custom_metadata_map['names'])
        if len(names) != len(CARDS) or tuple(names[i] for i in range(len(names))) != CARDS:
            raise ValueError('ONNX metadata class order differs from generate.CARDS')
        if self.input.shape != [1, 3, self.size, self.size] or not isinstance(self.size, int):
            raise ValueError(f'Expected a fixed square single-image input, got {self.input.shape}')
        warmup = np.zeros((1, 3, self.size, self.size), dtype=np.float32)
        self.session.run(None, {self.input.name: warmup})

    def __call__(self, image, threshold):
        height, width = image.shape[:2]
        scale = self.size / max(height, width)
        resized = cv2.resize(image, (round(width * scale), round(height * scale)))
        top = (self.size - resized.shape[0]) // 2
        left = (self.size - resized.shape[1]) // 2
        padded = np.full((self.size, self.size, 3), 114, dtype=np.uint8)
        padded[top:top + resized.shape[0], left:left + resized.shape[1]] = resized
        tensor = padded[:, :, ::-1].transpose(2, 0, 1)[None].astype(np.float32) / 255
        raw = self.session.run(None, {self.input.name: tensor})[0][0]
        if raw.shape[0] != 4 + len(CARDS):
            raise ValueError(f'Expected an unfiltered YOLO detection output, got {raw.shape}')
        scores = raw[4:].max(axis=0)
        selected = np.flatnonzero(scores >= threshold)
        if not selected.size:
            return []
        scores = scores[selected]
        classes = raw[4:, selected].argmax(axis=0)
        boxes = raw[:4, selected].T.copy()
        boxes[:, :2] -= boxes[:, 2:] / 2
        keep = cv2.dnn.NMSBoxesBatched(boxes.tolist(), scores.tolist(), classes.tolist(),
                                      MIN_DETECTION_SCORE, .70)
        boxes[:, 0] -= left
        boxes[:, 1] -= top
        boxes /= scale
        return [{'card': CARDS[classes[i]], 'score': float(scores[i]), 'box': boxes[i].tolist()}
                for i in np.asarray(keep).reshape(-1)[:300]]
