# Contributing to Deepwater

New here? Start with [README.md](README.md) and [docs/DEVELOPING.md](docs/DEVELOPING.md); AI agents read [AGENTS.md](AGENTS.md).

## Commits and pull requests

Use [Conventional Commits](https://www.conventionalcommits.org/): `type(scope): summary`, for example
`feat(echo): add listening drill` or `fix(harbor): keep the country filter`. Types: feat, fix, refactor, perf, docs,
test, build, ci, chore, style, revert. CI checks pull request titles. To check commits locally, run once per clone:

    git config core.hooksPath .githooks

## Code format

Java uses Palantir Java Format through Spotless. Only files changed since `main` are checked:

    gradle :backend:spotlessApply   # format
    gradle :backend:spotlessCheck   # what CI runs

## Tests

    gradle :backend:test            # unit, API and architecture tests; coverage in backend/build/reports/jacoco

`PostgresIntegrationTest` runs against a real PostgreSQL in Docker and is skipped when Docker is not running.
`ModuleBoundariesTest` holds the module rules; see docs/architecture/adr/0004-module-boundaries-and-cross-cutting-web.md.
