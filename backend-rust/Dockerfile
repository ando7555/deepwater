# The Rust benchmark slice as one small image. Build from the repository root:
#   docker build -f backend-rust/Dockerfile -t deepwater-rust .
# At start it runs the shared schema.sql and stores the sample jobs, so an empty database works.
# Not built in the cloud sandbox (no Docker daemon there).

FROM rust:1.97-bookworm AS build
WORKDIR /src
COPY backend-rust/ ./
RUN cargo build --release --locked && strip target/release/deepwater

FROM gcr.io/distroless/cc-debian12:nonroot
COPY --from=build /src/target/release/deepwater /app/deepwater
COPY backend/src/main/resources /app/resources
ENV SERVER_ADDRESS=0.0.0.0 PORT=8080 DEEPWATER_RESOURCES=/app/resources
EXPOSE 8080
USER nonroot
ENTRYPOINT ["/app/deepwater"]
