# Benchmark scripts

Used for section 6 of `docs/rust/JAVA_GO_RUST_COMPARISON.md`. They expect PostgreSQL on localhost:5433 with three
databases (`deepwater_java`, `deepwater_go`, `deepwater_rust`) set up by the Java or Go backend, and the three
servers built (`backend/build/libs/*.jar`, Go binary at `/tmp/dw`, `backend-rust/target/release/deepwater`).

- `seed.sql`: adds the same 1,200 generated postings to a database (`psql -d deepwater_x -f seed.sql`).
- `parity.py`: registers an account on each server (Java 8092, Go 8091, Rust 8093) and checks 16 requests give the
  same JSON in all three.
- `bench.py java|go|rust`: starts one server pinned to CPUs 0-1, measures start time and memory, then runs
  [oha](https://github.com/hatoo/oha) (pinned to CPU 3) against five endpoints. Pin PostgreSQL to CPU 2 first.
- `loc.py`: counts code lines per rule group in the three languages.
