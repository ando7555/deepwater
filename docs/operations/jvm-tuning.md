# Java backend: job-search speed and JVM settings

Measured on 2026-12-11 on one machine, the backend pinned to 2 cores, 1,218 Harbor postings (full report and scripts
in draft PR #143, `docs/rust/JAVA_VS_RUST.md`).

## Job search reads each posting once

Java Flight Recorder showed 75% of `GET /api/v1/harbor/jobs` time in regular expressions: every search re-read every
posting. `JobFacts` holds what depends only on a posting's text (skills, job family, language need, hiring steps), and
`JobSearchService` keeps it per posting until the posting changes. The score rule did not change; 16 of 16 test
requests give byte-identical answers before and after.

| | Before | After |
|---|---|---|
| Job search, req/s | 10 | 177 |
| Job search, p50 / p99 | 429 / 556 ms | 22 / 45 ms |
| CPU per search | 209 ms | 9 ms |

## JVM settings in the Dockerfile

`JAVA_OPTS="-XX:+UseSerialGC -Xmx384m -XX:+ExitOnOutOfMemoryError"`, and the jar is extracted at build time.

- Without a heap cap the JVM takes up to a quarter of the host's RAM; live Railway showed about 850 MB.
- Serial GC suits 1 to 2 CPUs: less memory and fewer threads than G1.
- The benchmark peaked at 375 MB with a 256 MB heap; 384 MB leaves room for CV uploads, news feeds and AI calls.
- An out-of-memory error exits, so Railway restarts the service (restart policy ON_FAILURE).

To change the settings without a new build, set `JAVA_OPTS` on the Railway backend service.

Not used: Java 25's AOT cache (start-up 5.75 to 3.2 s) needs a training run of the app at build time, which needs a
database the Docker build does not have.
