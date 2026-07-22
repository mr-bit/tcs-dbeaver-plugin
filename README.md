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
- **Index listing** via TCS `system.index.indexes`: the Indexes tab shows all
  indexes (PK + secondary) with uniqueness, columns, and method — Flight SQL has
  no `getIndexInfo` support, so the plugin reads from the TCS system table instead.

## Connecting to TCS

TCS does not support encryption. Use:

```
jdbc:arrow-flight-sql://localhost:50051?useEncryption=0
```

with user `tcs` and password `tcs` (adjust to your TCS auth config).

## Building

Requires JDK 21 + Maven + Tycho (built and tested with Tycho 5.0.3). The build
resolves all DBeaver dependencies from a **DBeaver CE installation** used as the
target platform.

1. Point `tcs.target` at a DBeaver CE install's `plugins/` directory (the
   `<location path="..." type="Directory"/>` entry). Any DBeaver CE of a
   compatible version works (developed against 26.1.x).
2. Build:

   ```bash
   mvn package
   ```

3. The p2 update site is produced at:

   ```
   org.jkiss.dbeaver.ext.tarantool.tcs.update-site/target/repository/
   ```

   and zipped as `org.jkiss.dbeaver.ext.tarantool.tcs.update-site-*.zip`.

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
(`DBEAVER_CE_URL` in the workflow — pinned to `26.1.2`; bump it when you move to
a newer DBeaver).

## Tests

The parser (`TcsPlanParser`) is pure Java and unit-tested. The test source is in
`test/TcsPlanParserTest.java` (JUnit 5). To run it locally:

```bash
# Prerequisites: JDK 21, a DBeaver CE install (for model classes), JUnit 5.
PLUGIN=<plugin>/target/classes          # after `mvn package`
MODEL=<dbeaver>/plugins/org.jkiss.dbeaver.model_*.jar
JKISS=<dbeaver>/plugins/org.jkiss.utils_*.jar
ECJARS=<dbeaver>/plugins/*              # Eclipse p2 jars (for DBCPlanNodeKind)
JUNIT=junit-platform-console-standalone-6.1.0.jar

javac -cp "$PLUGIN:$MODEL:$JKISS:$JUNIT" -d /tmp/test test/TcsPlanParserTest.java
java -jar $JUNIT execute --class-path /tmp/test:$PLUGIN:$MODEL:$JKISS:$ECJARS \
  --select-class org.jkiss.dbeaver.ext.tarantool.tcs.test.TcsPlanParserTest --details=tree
```

The CI does not run these tests (the DBeaver test platform is not in the target).
They can also be run inside a full DBeaver development environment.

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
- `tcs.target` — Tycho target definition (points at a DBeaver install)
- `pom.xml` — parent pom
