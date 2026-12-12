# Benchmark scripts

Used for `docs/rust/JAVA_VS_RUST.md`. They expect PostgreSQL on localhost:5433 with two
databases (`deepwater_java`, `deepwater_rust`) and both servers built (`backend/build/libs/*.jar`,
`backend-rust/target/release/deepwater`).

- `seed.sql`: adds the same 1,200 generated postings to a database (`psql -d deepwater_x -f seed.sql`).
- `parity.py`: registers an account on each server (Java 8092, Rust 8093) and checks 16 requests give the
  same JSON in both.
- `bench.py java|rust`: starts one server pinned to CPUs 0-1, measures start time and memory, then runs
  [oha](https://github.com/hatoo/oha) (pinned to CPU 3) against five endpoints. Pin PostgreSQL to CPU 2 first.
- `loc.py`: counts code lines per rule group in Java and Rust.
