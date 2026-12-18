# Local embedding model notice

Model: sentence-transformers/all-MiniLM-L6-v2 (Apache-2.0 metadata).
Source and model card: https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2
Pinned revision: 1110a243fdf4706b3f48f1d95db1a4f5529b4d41
Artifact: onnx/model_quint8_avx2.onnx. Model/tokenizer SHA-256 values are in download_model.py.

The upstream model and tokenizer are unmodified. This service adds windowed pooling for long chunks and uses a distinct windowed-v1 identity. Model output is not guaranteed factual or correct for every semantic query. The bundled Apache-2.0 license applies to model data; third-party Python packages retain their own licenses.
