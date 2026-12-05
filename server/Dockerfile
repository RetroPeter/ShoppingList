# Build the public browser client separately; Node never enters the runtime.
FROM --platform=$BUILDPLATFORM node:22-bookworm-slim AS web
WORKDIR /web
COPY web/package*.json ./
RUN npm ci
COPY web/ ./
RUN npm run build

FROM python:3.12-slim AS build

COPY requirements.txt /tmp/
RUN pip install --no-cache-dir -r /tmp/requirements.txt
# app/ includes bundled privacy texts and the project logo.
COPY app/ /rootfs/srv/app/
COPY --from=web /app/web/ /rootfs/srv/app/web/
COPY container/rootfs.sh /tmp/
RUN sh /tmp/rootfs.sh


FROM scratch

COPY --from=build /rootfs /
# Owner of the only writable places, explicitly (COPY does not have to
# keep it).
COPY --from=build --chown=65532:65532 /rootfs/data/ /data/
COPY --from=build --chown=65532:65532 /rootfs/tmp/ /tmp/

# Libraries are found via LD_LIBRARY_PATH (rootfs.sh puts them all there);
# SQLite and Python only ever write to /data and /tmp.
ENV PATH=/usr/local/bin \
    LD_LIBRARY_PATH=/usr/local/lib \
    HOME=/tmp \
    SQLITE_TMPDIR=/tmp \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    SHOPPINGLIST_DB=/data/shoppinglist.db

# Unprivileged user (no root inside the container either). A bind-mounted
# data directory must be writable for it: chown 65532:65532 data
USER 65532:65532
WORKDIR /srv
VOLUME /data
EXPOSE 8080

# Exactly ONE worker (never add --workers): long-poll wake-ups, rate limits
# and the cleanup task live in the server process.
# --no-access-log: client IPs are never written to logs.
# --proxy-headers: the client IP (rate limits) comes from X-Forwarded-For,
# but only from proxies listed in FORWARDED_ALLOW_IPS (set it in the compose file).
CMD ["python3", "-m", "uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8080", "--proxy-headers", "--no-access-log"]
