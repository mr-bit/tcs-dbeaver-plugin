# Tarantool TCS DBeaver Plugin (out-of-tree)

Standalone DBeaver CE plugin that adds **EXPLAIN / EXPLAIN ANALYZE** plan support
for [Tarantool Column Storage (TCS)](https://github.com/tarantool/tcs) over the
Apache Arrow Flight SQL JDBC driver.

This is the **out-of-tree** distribution: it builds into a p2 update site that
clients install into their existing DBeaver CE (no rebuild of DBeaver needed).

## What it provides

- A `Tarantool TCS` driver descriptor: `jdbc:arrow-flight-sql://{host}[:{port}]`,
  default port `50051`. The `flight-sql-jdbc-driver` jar is fetched from Maven
  Central automatically when a connection is configured.
- `EXPLAIN` and `EXPLAIN ANALYZE` rendered as a plan tree (operator nodes,
  attributes, runtime metrics) via DBeaver's standard plan viewer.
- An EXPLAIN options dialog (ANALYZE / VERBOSE) and a confirmation prompt when
  ANALYZE is run on a write statement.
- **Index listing** via TCS `system.index.indexes`: the Indexes tab shows secondary
  indexes (the PK is shown in the separate Primary Keys tab) with uniqueness,
  columns, and method (tree/minmax) — Flight SQL has no `getIndexInfo` support, so
  the plugin reads from the TCS system table instead.

## Connecting to TCS

TCS does not support encryption. Use:

```
jdbc:arrow-flight-sql://localhost:50051?useEncryption=0
```

with user `tcs` and password `tcs` (adjust to your TCS auth config).

In a sharded cluster, point DBeaver at the scheduler (the query-routing entry
point), not a storage node; index metadata and other queries are served there.

## Building

Requires JDK 21 + Maven + Tycho (built and tested with Tycho 5.0.3). The build
resolves all DBeaver dependencies from a **DBeaver CE installation** used as the
target platform.

`tcs.target` is a **template** containing the token `@dbeaver.plugins.path@`. The
Makefile substitutes that token with your DBeaver CE `plugins/` directory and
writes the result to the gitignored `target/tcs.target`, which Tycho consumes.
(Tycho resolves the target platform during project loading, before any Maven
phase, so the substitution must happen up-front — it cannot be done by Maven
filtering.)

1. Build (generates `target/tcs.target` and runs `mvn package`):

   ```bash
   make build DBEAVER_PLUGINS=/path/to/dbeaver/plugins
   ```

2. The p2 update site is produced at:

   ```
   org.jkiss.dbeaver.ext.tarantool.tcs.update-site/target/repository/
   ```

   and zipped as `org.jkiss.dbeaver.ext.tarantool.tcs.update-site-*.zip`.

`make build` stays build-only. To build **and** run the tests in one invocation,
use `make verify` (see [Tests](#tests)).

> Note: a bare `mvn package` does not work on a clean checkout, because
> `target/tcs.target` would not exist yet. Use `make build` (or generate it
> first: `sed 's|@dbeaver.plugins.path@|/path/to/dbeaver/plugins|' tcs.target >
> target/tcs.target`).

## Distributing to clients

The build produces a p2 update site at
`org.jkiss.dbeaver.ext.tarantool.tcs.update-site/target/repository/` (and a zip).
Two distribution channels, both fed by the CI workflow in
`.github/workflows/release-update-site.yml`:

1. **GitHub Pages (live update site).** On a `v*` tag (or manual run) the workflow
   publishes `repository/` to GitHub Pages. Clients add the Pages URL once via
   **Help → Install New Software → Add…** and DBeaver sees new versions
   automatically. Requires the repo's **Settings → Pages → Source = GitHub Actions**.
2. **GitHub Release zip (offline).** The same workflow attaches `update-site.zip`
   to the GitHub Release. Clients download it and install from a local `file://`
   URL, or drop the plugin jar into `<dbeaver>/dropins/`.

### Releasing a new version

You don't edit versions by hand. The CI derives the version from the git tag and
rewrites it everywhere (`MANIFEST.MF`, `feature.xml`, all `pom.xml`) in one step
via the `tycho-versions` plugin.

1. Tag and push: `git tag v1.1.0 && git push origin v1.1.0`.
2. The workflow sets the version to `1.1.0`, builds against official DBeaver CE,
   publishes to Pages, and attaches the zip to the Release.

p2 treats a higher version as an update, so the tag number is what lets clients
see the new release. The repo sources stay on the dev version (`1.0.0-SNAPSHOT` /
`1.0.0.qualifier`).

To bump the dev version locally (optional, e.g. after a release branch):

```bash
mvn org.eclipse.tycho:tycho-versions-plugin:5.0.3:set-version -DnewVersion=1.1.0-SNAPSHOT
```

This updates all six version locations consistently.

The CI downloads an official DBeaver CE tarball as the target platform
(`DBEAVER_CE_VERSION` in the workflow; bump it when you move to a newer DBeaver).

## Tests

Unit tests live in `test/` (in proper package layout) and run on JUnit Platform
6.1.0 (`junit-platform-console-standalone`). Two test classes:

- `TcsPlanParserTest` — the indent-format plan parser. It exercises DBeaver model
  types (`DBCPlanNodeKind`, `DBPPropertyDescriptor`), so it needs the DBeaver
  target platform on the classpath.
- `TcsSqlTest` — the pure SQL classification helpers (`TcsSql`, used by
  `TcsQueryPlanner` to detect write statements before `EXPLAIN ANALYZE`). It has
  no DBeaver dependency and can be compiled and run with JUnit alone.

The single source of truth is:

```bash
make verify DBEAVER_PLUGINS=/path/to/dbeaver/plugins   # build + tests
```

`make verify` generates `target/tcs.target`, runs `mvn verify`, and the
`integration-test` phase invokes `make test` (via `maven-antrun-plugin`). Tests
are skipped automatically when `-Ddbeaver.plugins.path` is not supplied, so a
plain `mvn verify` without a target platform does not fail — it just skips tests.

To run only the tests (after a build):

```bash
make test DBEAVER_PLUGINS=/path/to/dbeaver/plugins
```

The CI workflow (`.github/workflows/release-update-site.yml`) runs the tests on
every push, PR, and tag, so a broken parser or write-query detector cannot land.

The `TcsSqlTest` class can also be run in isolation with no DBeaver install:

```bash
JUNIT=junit-platform-console-standalone-6.1.0.jar
SRC=org.jkiss.dbeaver.ext.tarantool.tcs/src
javac -cp $JUNIT -d /tmp/test \
  $SRC/org/jkiss/dbeaver/ext/tarantool/tcs/model/plan/TcsSql.java \
  test/org/jkiss/dbeaver/ext/tarantool/tcs/model/plan/TcsSqlTest.java
java -jar $JUNIT execute --class-path /tmp/test \
  --select-class org.jkiss.dbeaver.ext.tarantool.tcs.model.plan.TcsSqlTest --details=tree
```

The DBeaver-coupled tests can also be run inside a full DBeaver development
environment.

## Compatibility caveat

This plugin depends on DBeaver **internal** APIs
(`org.jkiss.dbeaver.ext.generic` — `GenericDataSource`/`GenericMetaModel`, the
`org.jkiss.dbeaver.generic.meta` extension point, `AbstractExecutionPlan`, etc.).
These are not guaranteed stable across DBeaver major versions — pin and test
against the DBeaver versions your clients use.

## Layout

- `org.jkiss.dbeaver.ext.tarantool.tcs/` — the plugin (sources + manifest + plugin.xml)
- `org.jkiss.dbeaver.ext.tarantool.tcs.feature/` — the feature wrapping the plugin
- `org.jkiss.dbeaver.ext.tarantool.tcs.update-site/` — `eclipse-repository`
  (category.xml) producing the p2 update site
- `tcs.target` — Tycho target definition **template** (`@dbeaver.plugins.path@`
  token; Makefile/CI substitute it into `target/tcs.target`)
- `pom.xml` — parent pom
