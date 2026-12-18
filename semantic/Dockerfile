FROM python:3.12-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 TOKENIZERS_PARALLELISM=false
WORKDIR /app
COPY requirements.lock.txt .
RUN pip install --no-cache-dir -r requirements.lock.txt
COPY download_model.py .
RUN python download_model.py /models
COPY server.py test_server.py MODEL-NOTICE.md MODEL-LICENSE.txt ./
USER 65534:65534
EXPOSE 8081
CMD ["python", "server.py"]
