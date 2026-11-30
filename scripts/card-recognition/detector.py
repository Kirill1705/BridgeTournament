"""Model, image preparation and output decoding shared by training and inference."""

import cv2
import numpy as np
import torch
from torch import nn

from generate import RANKS, SUITS


STRIDE = 4
RANK_START = 1
SUIT_START = RANK_START + len(RANKS)
BOX_START = SUIT_START + len(SUITS)
CHANNELS = BOX_START + 4


def conv(inputs, outputs, kernel=3, stride=1, groups=1):
    return nn.Sequential(
        nn.Conv2d(inputs, outputs, kernel, stride, kernel // 2, groups=groups, bias=False),
        nn.BatchNorm2d(outputs),
        nn.SiLU(inplace=True),
    )


class ResidualBlock(nn.Module):
    def __init__(self, width, dilation=1):
        super().__init__()
        self.layers = nn.Sequential(
            nn.Conv2d(width, width, 3, padding=dilation, dilation=dilation, groups=width, bias=False),
            nn.BatchNorm2d(width),
            nn.SiLU(inplace=True),
            conv(width, width * 2, 1),
            nn.Conv2d(width * 2, width, 1, bias=False),
            nn.BatchNorm2d(width),
        )
        self.activation = nn.SiLU(inplace=True)

    def forward(self, image):
        return self.activation(image + self.layers(image))


class CardDetector(nn.Module):
    def __init__(self):
        super().__init__()
        self.fine = nn.Sequential(conv(3, 12, stride=2), conv(12, 24, stride=2), ResidualBlock(24))
        self.coarse = nn.Sequential(conv(24, 40, stride=2), ResidualBlock(40), ResidualBlock(40, 2), ResidualBlock(40))
        self.up = nn.Upsample(scale_factor=2, mode='nearest')
        self.decode = nn.Sequential(conv(64, 32, 1), ResidualBlock(32), ResidualBlock(32), nn.Conv2d(32, CHANNELS, 1))
        with torch.no_grad():
            self.decode[-1].bias[0] = -2.7

    def forward(self, image):
        fine = self.fine(image)
        coarse = self.up(self.coarse(fine))
        return self.decode(torch.cat((fine, coarse), dim=1))


def prepare_image(bgr, size):
    height, width = bgr.shape[:2]
    scale = min(size / width, size / height)
    resized_width, resized_height = round(width * scale), round(height * scale)
    resized = cv2.resize(bgr, (resized_width, resized_height), interpolation=cv2.INTER_AREA if scale < 1 else cv2.INTER_LINEAR)
    top, left = (size - resized_height) // 2, (size - resized_width) // 2
    letterbox = np.full((size, size, 3), 114, dtype=np.uint8)
    letterbox[top:top+resized_height, left:left+resized_width] = resized
    return letterbox.transpose(2, 0, 1)[None].astype(np.float32) / 255, (scale, left, top)


def softmax(values):
    weights = np.exp(values - values.max(axis=0, keepdims=True))
    return weights / weights.sum(axis=0, keepdims=True)


def sigmoid(value):
    return 1 / (1 + np.exp(-np.clip(value, -30, 30)))


def decode_output(output, threshold, transform=(1, 0, 0)):
    scale, left, top = transform
    probabilities = sigmoid(output[0])
    maxima = cv2.dilate(probabilities, np.ones((3, 3), np.uint8))
    rows, cols = np.where((probabilities == maxima) & (probabilities >= threshold))
    if not len(rows):
        return []
    logits = output[:, rows, cols]
    rank_probs = softmax(logits[RANK_START:SUIT_START])
    suit_probs = softmax(logits[SUIT_START:BOX_START])
    ranks = rank_probs.argmax(axis=0)
    suits = suit_probs.argmax(axis=0)
    dx, dy = sigmoid(logits[BOX_START:BOX_START+2])
    width, height = np.exp(np.clip(logits[BOX_START+2:BOX_START+4], -.5, 4)) * STRIDE
    scores = probabilities[rows, cols] * np.sqrt(rank_probs.max(axis=0) * suit_probs.max(axis=0))
    x = ((cols + dx) * STRIDE - width / 2 - left) / scale
    y = ((rows + dy) * STRIDE - height / 2 - top) / scale
    hits = []
    for index in scores.argsort()[::-1]:
        if scores[index] < threshold:
            break
        hits.append({
            'card': RANKS[ranks[index]] + SUITS[suits[index]],
            'score': float(scores[index]),
            'box': [float(x[index]), float(y[index]), float(width[index] / scale), float(height[index] / scale)],
        })
    return hits


def unique_cards(hits):
    return set(hit['card'] for hit in hits)
