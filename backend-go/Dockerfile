# The Go backend as one small image. Build from the repository root, because it reads the Java backend's resources
# (schema.sql, courses, exams, Harbor data, prompts) and the AI roles:
#   docker build -f backend-go/Dockerfile -t deepwater-go .
# The Java backend's image needs a JDK and is several hundred MB; this one is a static binary on a distroless base.

FROM golang:1.26 AS build
WORKDIR /src/backend-go
COPY backend-go/go.mod backend-go/go.sum ./
RUN go mod download
COPY backend-go/ ./
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /out/deepwater ./cmd/deepwater

FROM gcr.io/distroless/static-debian12:nonroot
WORKDIR /app
COPY --from=build /out/deepwater /app/deepwater
COPY backend/src/main/resources /app/resources
COPY ai-workspace/roles.json /app/roles.json
ENV DEEPWATER_RESOURCES=/app/resources \
    DEEPWATER_WORKSPACE_ROLES=/app/roles.json \
    SERVER_ADDRESS=0.0.0.0 \
    PORT=8080
EXPOSE 8080
USER nonroot
ENTRYPOINT ["/app/deepwater"]
