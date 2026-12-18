---
name: docker
description: Build, run and review container images for a Spring Boot backend and a static React frontend - multi-stage builds, layer caching, small and secure runtime images, JVM memory in containers, health checks, local dependencies with Docker Compose, and Testcontainers. Use when the user mentions Docker, Dockerfile, image size, docker compose, a container that will not start, slow builds, or deploying a container to a platform such as Railway.
argument-hint: "<Dockerfile, service or problem>"
skills:
  - mentor
---

# Docker

Target: $ARGUMENTS

Read the repository's Dockerfiles, `.dockerignore`, `docker-compose.yml` and the deploy notes
(`docs/DEVELOPING.md` or operations docs) first. The platform may build the image for you (Railway
builds the Dockerfile on each deploy), so a change to a Dockerfile is a change to production: test
the build locally and say so in the PR.

## A good backend image (Spring Boot)

1. **Multi-stage.** Build stage with the JDK and build tool; runtime stage with only a JRE/JDK
   runtime and the app. Never ship the build tool or sources.
2. **Cache dependencies.** Copy build files first, resolve dependencies, then copy sources, so a
   code change does not re-download the world.
3. **Extract the jar** (`java -Djarmode=tools -jar app.jar extract`) so classes load from plain
   jars: faster start and better layer reuse.
4. **Run as a non-root user** (`USER` with a fixed uid). Read-only file system where possible.
5. **Size the JVM for the container**: cap the heap (`-Xmx` or `-XX:MaxRAMPercentage`), pick a GC
   for the CPU count (Serial on 1-2 CPUs), `-XX:+ExitOnOutOfMemoryError` so the platform restarts it.
   Keep overrides in an env var (`JAVA_OPTS`).
6. **Listen on `0.0.0.0`** and the port the platform gives (`PORT`/`SERVER_PORT`).
7. **Health**: Spring Boot Actuator liveness/readiness endpoints; point the platform's health check
   at them. Liveness must not depend on the database; readiness may.
8. **Exec form entrypoint** (`exec java ...`) so signals reach the JVM and shutdown is graceful
   (`server.shutdown=graceful`).
9. **Pin base image versions** (major at least); rebuild regularly for security patches.

## A good frontend image (React/Vite)

Build stage with Node (`npm ci`, `npm run build`), runtime with a small web server (nginx) serving
`dist/`. Build-time variables (`VITE_*`) are baked into the bundle: they are public, never secrets,
and changing one needs a rebuild. Add an SPA fallback to `index.html` and long cache headers for
hashed assets.

## Hygiene

- `.dockerignore` excludes `.git`, `node_modules`, `build/`, `target/`, `.env*`, IDE folders.
- **No secrets in images**: not in `ENV`, `ARG` or copied files. Secrets come from the platform's
  variables at runtime.
- One process per container. Logs to stdout/stderr.
- Scan the image (`docker scout cves`, Trivy) before a release; fix criticals.

## Local development

- `docker compose up postgres` for dependencies; the app itself usually runs from the IDE for fast
  feedback. Bind ports to `127.0.0.1`, local-only passwords from env with a default.
- Mount the schema file into the database's init folder so a fresh volume matches production.
- Testcontainers starts disposable databases for tests; see `spring-boot-testing`.

## Debugging a container

| Symptom | Check |
| --- | --- |
| Exits at once | `docker logs <id>`; entrypoint path; missing env var; wrong Java version |
| OOM killed | Heap vs container limit; metaspace; thread count |
| Works locally, not on the platform | Port binding (`0.0.0.0`, `PORT`), health check path, env vars set on the service |
| Slow builds | Layer order, `.dockerignore`, dependency cache |
| Huge image | Build tools in runtime stage, no multi-stage, fat base image |

Report measured numbers (image size, start time, memory) with the command that produced them.
