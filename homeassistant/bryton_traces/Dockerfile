FROM ghcr.io/home-assistant/base-python:3.14-alpine3.24

RUN pip install --no-cache-dir fitdecode==0.11.0

WORKDIR /app
COPY traces ./traces

CMD ["python3", "-u", "-m", "traces"]
