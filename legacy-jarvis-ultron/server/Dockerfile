# Obscura is used only as a fixed, non-stealth webpage text reader.
# Pin the exact upstream release asset and verify its published SHA-256.
FROM python:3.12-slim AS obscura-download
ARG OBSCURA_VERSION=0.2.9
ARG OBSCURA_SHA256=49e252e1d030f367fd1c8cbf62a456b70cbacf4be5e848cb96f39eaec3b5aad5
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl \
    && rm -rf /var/lib/apt/lists/* \
    && curl -fL --retry 3 \
      "https://github.com/h4ckf0r0day/obscura/releases/download/v${OBSCURA_VERSION}/obscura-x86_64-linux-no-render.tar.gz" \
      -o /tmp/obscura.tar.gz \
    && echo "${OBSCURA_SHA256}  /tmp/obscura.tar.gz" | sha256sum -c - \
    && mkdir -p /opt/obscura \
    && tar xzf /tmp/obscura.tar.gz -C /opt/obscura obscura \
    && chmod 755 /opt/obscura/obscura \
    && rm /tmp/obscura.tar.gz

FROM python:3.12-slim
WORKDIR /app
RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates libgcc-s1 \
    && rm -rf /var/lib/apt/lists/*
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY --from=obscura-download /opt/obscura/obscura /usr/local/bin/obscura
COPY . .
EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
