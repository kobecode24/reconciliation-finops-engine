# MinIO no longer publishes community images or binaries, only source.
# This builds the server and the mc client from the official tagged releases.
FROM golang:1.27-trixie@sha256:9e90ede802d84ae4c908cea5ebd9751386bd5c925d94e51c45b38844341e4e50 AS builder
ARG MINIO_VERSION=RELEASE.2025-10-15T17-29-55Z
ARG MC_VERSION=RELEASE.2025-08-13T08-35-41Z
# Go module versions can't be MinIO's release tags, so build from checkouts.
RUN git clone --quiet --depth 1 --branch "$MINIO_VERSION" https://github.com/minio/minio /src/minio \
 && git clone --quiet --depth 1 --branch "$MC_VERSION" https://github.com/minio/mc /src/mc
ENV CGO_ENABLED=0
RUN cd /src/minio && go build -trimpath -tags kqueue \
      -ldflags "-s -w -X github.com/minio/minio/cmd.ReleaseTag=$MINIO_VERSION" -o /out/minio .
RUN cd /src/mc && go build -trimpath \
      -ldflags "-s -w -X github.com/minio/mc/cmd.ReleaseTag=$MC_VERSION" -o /out/mc .

FROM alpine:3.22@sha256:49340b346798875b5592e5d420241f2f9cfba5f47e62ebb1446a1b34734e898f
COPY --from=builder /out/minio /out/mc /usr/bin/
EXPOSE 9000 9001
VOLUME /data
ENTRYPOINT ["minio"]
CMD ["server", "/data", "--console-address", ":9001"]
