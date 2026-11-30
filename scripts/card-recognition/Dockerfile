FROM python:3.14-slim AS runtime
WORKDIR /app
COPY scripts/card-recognition/serve-requirements.txt ./
RUN pip install --no-cache-dir -r serve-requirements.txt
COPY scripts/card-recognition/corner_model.py scripts/card-recognition/generate.py scripts/card-recognition/serve.py ./
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
USER 65534:65534
HEALTHCHECK --interval=10s --timeout=3s --start-period=10s --retries=3 CMD ["python", "-c", "from urllib.request import urlopen; urlopen('http://127.0.0.1:8080/health', timeout=2).close()"]
ENTRYPOINT ["python", "serve.py", "/models/hand.onnx", "--host", "0.0.0.0"]

FROM runtime AS release
COPY models/hand.onnx models/hand.onnx.sha256 /models/
RUN cd /models && sha256sum -c hand.onnx.sha256
