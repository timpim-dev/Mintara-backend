# Mintara Official & Self-Hosted Backend Image
# Build official image with your locally minted 64-bit encrypted tag (never pass MINTARA_OFFICIAL_KEY as build-arg!):
#   docker build -f backend/Dockerfile \
#     --build-arg MINTARA_IMAGE_TAG=official \
#     --build-arg MINTARA_OFFICIAL_TAG=MINTARA-OFFICIAL-XXXXXXXXXXXXXXXX \
#     -t ghcr.io/timpim-dev/mintara-backend:official .

FROM gradle:8.14.2-jdk17 AS build
WORKDIR /workspace
COPY . .
RUN if [ -f settings-backend.gradle.kts ]; then \
      ./gradlew -c settings-backend.gradle.kts :backend:installDist --no-daemon; \
    else \
      ./gradlew installDist --no-daemon; \
    fi

FROM eclipse-temurin:17-jre-jammy

ARG MINTARA_IMAGE_TAG=official
ARG MINTARA_OFFICIAL_TAG=""

LABEL org.opencontainers.image.title="Mintara Backend" \
      org.opencontainers.image.description="Mintara tenant-isolated backend supporting PostgreSQL, MySQL, Supabase, Firebase, and PocketBase" \
      org.opencontainers.image.source="https://github.com/timpim-dev/Mintara-backend" \
      app.mintara.image.tag="${MINTARA_IMAGE_TAG}" \
      app.mintara.official.tag64="${MINTARA_OFFICIAL_TAG}"

ENV MINTARA_IMAGE_TAG="${MINTARA_IMAGE_TAG}" \
    MINTARA_OFFICIAL_TAG="${MINTARA_OFFICIAL_TAG}" \
    MINTARA_DB_PROVIDER="postgres" \
    PORT="8080"

RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* \
    && groupadd -r mintara && useradd -r -g mintara mintara
WORKDIR /app
COPY --from=build /workspace/backend/build/install/backend/ /app/
RUN mkdir -p /var/lib/mintara/uploads && chown -R mintara:mintara /app /var/lib/mintara
USER mintara
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
  CMD curl -fsS http://127.0.0.1:8080/health || exit 1
ENTRYPOINT ["/app/bin/backend"]
