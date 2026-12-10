# The Rust benchmark slice as one small image. Build from the repository root:
#   docker build -f backend-rust/Dockerfile -t deepwater-rust .
# It expects a database that the Java or Go backend has already set up (it does not run schema.sql).
# Not built in the cloud sandbox (no Docker daemon there).

FROM rust:1.97 AS build
WORKDIR /src
COPY backend-rust/ ./
RUN cargo build --release --locked && strip target/release/deepwater

FROM gcr.io/distroless/cc-debian12:nonroot
COPY --from=build /src/target/release/deepwater /app/deepwater
ENV SERVER_ADDRESS=0.0.0.0 PORT=8080
EXPOSE 8080
USER nonroot
ENTRYPOINT ["/app/deepwater"]
