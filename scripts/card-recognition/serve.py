"""Serve the trained corner model over a private HTTP connection."""

import argparse
import hashlib
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, HTTPServer
from io import BytesIO
import json
import logging
from pathlib import Path
import re
from time import perf_counter
from uuid import uuid4

import cv2
import numpy as np
from PIL import Image, ImageOps

from corner_model import MIN_DETECTION_SCORE, YoloDetector
from generate import RANKS, SUITS


MAX_IMAGE_BYTES = 4 * 1024 * 1024
MAX_IMAGE_PIXELS = 16_000_000
HAND_SIZE = 13
CONFIDENCE_THRESHOLD = .65
REQUEST_ID_HEADER = 'X-Request-ID'
RESULT_HEADER = 'X-Recognition-Result'
CARD_COUNT_HEADER = 'X-Recognized-Card-Count'
DIAGNOSTICS_HEADER = 'X-Recognition-Diagnostics'
JSON_TYPE = 'application/json'
LOGGER = logging.getLogger('hand-recognition')


def ms_since(start):
    return round((perf_counter() - start) * 1000, 1)


def score_list(scored_cards):
    return ','.join(f'{card}={score:.4f}' for card, score in scored_cards) or '-'


def recognize(detector, photo, request_id, model_sha256=None):
    decode_started = perf_counter()
    with Image.open(BytesIO(photo)) as source:
        if source.width * source.height > MAX_IMAGE_PIXELS:
            LOGGER.warning('request_id=%s phase=decode size=%sx%s max_pixels=%s',
                           request_id, source.width, source.height, MAX_IMAGE_PIXELS)
            return None, 'image_too_large', None
        orientation = source.getexif().get(274)
        if orientation not in range(1, 9):
            orientation = None
        transposed = ImageOps.exif_transpose(source)
        rgb = np.asarray(transposed.convert('RGB'))
        LOGGER.info('request_id=%s phase=decode format=%s original=%sx%s decoded=%sx%s orientation=%s elapsed_ms=%s',
                    request_id, source.format, source.width, source.height, transposed.width, transposed.height,
                    orientation, ms_since(decode_started))
    image = cv2.cvtColor(rgb, cv2.COLOR_RGB2BGR)
    inference_started = perf_counter()
    LOGGER.info('request_id=%s phase=inference event=start input=%sx%s threshold=%.2f diagnostics_floor=%.2f',
                request_id, detector.size, detector.size, CONFIDENCE_THRESHOLD, MIN_DETECTION_SCORE)
    detections = detector(image, MIN_DETECTION_SCORE)
    scores = {}
    for hit in detections:
        card = hit['card']
        scores[card] = max(hit['score'], scores.get(card, 0.0))
    ranked = sorted(scores.items(), key=lambda item: item[1], reverse=True)
    candidates = [(card, score) for card, score in ranked if score >= CONFIDENCE_THRESHOLD]
    LOGGER.info('request_id=%s phase=inference event=done elapsed_ms=%s detections_after_nms=%s unique_cards=%s '
                'above_threshold=%s selected=%s overflow=%s below_threshold=%s', request_id, ms_since(inference_started),
                len(detections), len(scores), len(candidates), score_list(candidates[:HAND_SIZE]),
                score_list(candidates[HAND_SIZE:]), score_list(ranked[len(candidates):]))
    confidence = dict(candidates[:HAND_SIZE])
    diagnostic = {}
    if model_sha256 is not None:
        diagnostic['diagnostics'] = {
            'model_sha256': model_sha256,
            'image_width': image.shape[1],
            'image_height': image.shape[0],
            'box_format': 'xywh',
            'threshold': CONFIDENCE_THRESHOLD,
            'detection_floor': MIN_DETECTION_SCORE,
            'selected': list(confidence),
            'detections': detections,
        }
    if len(candidates) < HAND_SIZE:
        return diagnostic or None, 'fewer_than_thirteen', len(candidates)
    hand = '.'.join(''.join(rank for rank in reversed(RANKS) if rank + suit in confidence) for suit in SUITS)
    return {'hand': hand, 'confidence': confidence, **diagnostic}, 'recognized', None


class RecognitionServer(HTTPServer):
    def __init__(self, address, detector, model_sha256=None):
        super().__init__(address, RequestHandler)
        self.detector = detector
        self.model_sha256 = model_sha256

    def get_request(self):
        connection, address = super().get_request()
        connection.settimeout(8)
        return connection, address


class RequestHandler(BaseHTTPRequestHandler):
    def do_GET(self):
        self.respond(HTTPStatus.OK if self.path == '/health' else HTTPStatus.NOT_FOUND)

    def do_POST(self):
        candidate_id = self.headers.get(REQUEST_ID_HEADER, '')
        request_id = candidate_id if re.fullmatch(r'[a-zA-Z0-9_-]{1,64}', candidate_id) else uuid4().hex
        started = perf_counter()
        if self.path != '/recognize':
            self.complete(request_id, started, HTTPStatus.NOT_FOUND, 'invalid_endpoint')
            return
        try:
            length = int(self.headers.get('Content-Length', '0'))
        except ValueError:
            length = 0
        LOGGER.info('request_id=%s phase=http event=received declared_bytes=%s', request_id, length)
        if not 0 < length <= MAX_IMAGE_BYTES:
            self.complete(request_id, started, HTTPStatus.REQUEST_ENTITY_TOO_LARGE, 'invalid_body_length')
            return
        try:
            photo = self.rfile.read(length)
            if len(photo) != length:
                LOGGER.warning('request_id=%s phase=http expected_bytes=%s received_bytes=%s', request_id, length, len(photo))
                self.complete(request_id, started, HTTPStatus.UNPROCESSABLE_ENTITY, 'truncated_body')
                return
            wants_diagnostics = self.headers.get(DIAGNOSTICS_HEADER) == '1' and self.headers.get('Accept') == JSON_TYPE
            model_sha256 = self.server.model_sha256 if wants_diagnostics else None
            result, reason, card_count = recognize(self.server.detector, photo, request_id, model_sha256)
        except (Image.DecompressionBombError, OSError) as error:
            LOGGER.warning('request_id=%s phase=input error=%s', request_id, type(error).__name__)
            self.complete(request_id, started, HTTPStatus.UNPROCESSABLE_ENTITY, 'invalid_image')
            return
        except Exception:
            LOGGER.exception('request_id=%s phase=inference error=onnx_failed', request_id)
            self.complete(request_id, started, HTTPStatus.INTERNAL_SERVER_ERROR, 'onnx_failed')
            return
        if card_count is not None and result is not None:
            self.complete(request_id, started, HTTPStatus.UNPROCESSABLE_ENTITY, reason,
                          json.dumps(result, allow_nan=False).encode('ascii'), JSON_TYPE, card_count)
        elif result is None:
            self.complete(request_id, started, HTTPStatus.UNPROCESSABLE_ENTITY, reason, card_count=card_count)
        elif self.headers.get('Accept') == JSON_TYPE:
            self.complete(request_id, started, HTTPStatus.OK, reason,
                          json.dumps(result, allow_nan=False).encode('ascii'), JSON_TYPE)
        else:
            self.complete(request_id, started, HTTPStatus.OK, reason, result['hand'].encode('ascii'))

    def complete(self, request_id, started, status, reason, body=b'', content_type='text/plain; charset=utf-8',
                 card_count=None):
        LOGGER.info('request_id=%s outcome=%s http_status=%s total_ms=%s',
                    request_id, reason, int(status), ms_since(started))
        headers = {REQUEST_ID_HEADER: request_id, RESULT_HEADER: reason, 'Content-Type': content_type, 'Vary': 'Accept'}
        if card_count is not None:
            headers[CARD_COUNT_HEADER] = str(card_count)
        self.respond(status, body, headers)

    def respond(self, status, body=b'', headers=None):
        self.send_response(status)
        self.send_header('Content-Length', str(len(body)))
        for name, value in (headers or {}).items():
            self.send_header(name, value)
        self.end_headers()
        if body:
            self.wfile.write(body)

    def log_request(self, code='-', size='-'):
        # POSTs are logged above with the request ID. Health probes need no access log.
        pass


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('model')
    parser.add_argument('--host', default='127.0.0.1')
    parser.add_argument('--port', type=int, default=8080)
    parser.add_argument('--threads', type=int, default=2)
    args = parser.parse_args()
    logging.basicConfig(level=logging.INFO, format='%(asctime)s %(levelname)s %(name)s %(message)s')
    cv2.setNumThreads(1)
    model = Path(args.model)
    started = perf_counter()
    LOGGER.info('Loading ONNX model=%s bytes=%s threads=%s threshold=%.2f',
                model.name, model.stat().st_size, args.threads, CONFIDENCE_THRESHOLD)
    with model.open('rb') as source:
        model_sha256 = hashlib.file_digest(source, 'sha256').hexdigest()
    detector = YoloDetector(args.model, args.threads, reuse_buffers=False)
    with RecognitionServer((args.host, args.port), detector, model_sha256) as server:
        LOGGER.info('ONNX worker ready host=%s port=%s input=%sx%s elapsed_ms=%s',
                    args.host, server.server_port, detector.size, detector.size, ms_since(started))
        server.serve_forever()


if __name__ == '__main__':
    main()
