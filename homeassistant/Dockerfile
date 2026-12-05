# Home Assistant add-on image. Built by CI with the repository root as context
# (see .github/workflows/homeassistant.yml); the server itself is unchanged.
FROM --platform=$BUILDPLATFORM node:22-bookworm-slim AS web
WORKDIR /web
COPY server/web/package*.json ./
RUN npm ci
COPY server/web/ ./
RUN npm run build

FROM python:3.12-slim
COPY server/requirements.txt /tmp/
RUN pip install --no-cache-dir -r /tmp/requirements.txt && rm /tmp/requirements.txt
WORKDIR /srv
# app/ includes bundled privacy texts and the project logo.
COPY server/app/ /srv/app/
COPY --from=web /app/web/ /srv/app/web/
COPY homeassistant/run.py /srv/run.py

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1
EXPOSE 8080
# Exactly ONE worker, see server/Dockerfile.
CMD ["python3", "/srv/run.py"]
