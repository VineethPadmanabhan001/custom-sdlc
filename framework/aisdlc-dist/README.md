# aisdlc-dist

This project makes the three files that a developer installs, and checks that they belong together.

## What it does

- Puts three files into `target/dist`, all with the same version in their names. They always travel together.
- `aisdlc-<version>.jar` is the tool for the command line. It is the one large jar that `aisdlc-cli` builds, copied under its release name.
- `aisdlc-ui-<version>.jar` is the web UI, as `aisdlc-ui` builds it: a Spring Boot jar with its own libraries and both Copilot SDKs inside.
- `aisdlc-platform-<version>.zip` is the content without Java code, taken from the folder `platform`: the settings, the agents and skills (the Copilot plugin), the brief templates, the instructions, the guard script, a small test project for the self-test, and sample team knowledge.
- Tests the finished files: the right names, nothing missing in the zip, both jars built as they should be, and a UI jar that starts.
- Has no Java code of its own apart from these tests. Setup and update, which read the three files, are in `aisdlc-install`.

## Where it sits

- **Uses:** `aisdlc-cli`, `aisdlc-ui`
- **Used by:** nothing of aisdlc
- **Commands:** none
- **Main outside library:** none (the work is done by Maven's assembly plugin)

## Start reading here

This project has no main classes, so start with its files.

| Class | What it is |
|---|---|
| `pom.xml` | Runs the two assemblies in the phase `package`, and the tests of the finished files in `verify`. |
| `src/assembly/platform-zip.xml` | Which parts of the folder `platform` go into the zip. |
| `src/assembly/jars.xml` | Copies the two jars under their release names. |
| `platform/compatibility.yaml` | The release number, and the versions of the Copilot CLI, the SDKs and Java that the release was tested with. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-dist -am "-Dtest=aisdlc/dist/**/*Test,!**/*ArtefactsTest" "-Dsurefire.failIfNoSpecifiedTests=false" test

- This runs only `CompatibilityYamlTest`. The other two, `DistArtefactsTest` and `UiJarDistArtefactsTest`, open the finished files, so they run in `verify`, after packaging. Naming them with `-Dtest` runs them too early, on no files or on old ones. The first task below runs them properly.
- `platform/compatibility.yaml` is kept by hand. After a change of Java, Spring Boot, an SDK, the contract validator or the tested Copilot CLI, change it and the expected values in `CompatibilityYamlTest`. `aisdlc doctor` compares a developer's machine with this file.
- `UiJarDistArtefactsTest` names the two SDK jars with their versions. Change it together with the SDK versions in the `pom.xml` of `framework`.
- `target/dist` is not emptied by a build. After a new version the old files still lie there, and the tests and the setup refuse the mix. Build with `clean` then.
- `RealDistTest` in `aisdlc-install` installs from this `target/dist` when it exists. That module is built before this one, so it tests the files of the build before.

## Extend it

### Build the three files and check them

1. In the folder `framework` run `mvn -B install -DskipTests`. It builds all modules and takes a few minutes.
2. Run `mvn -B -pl aisdlc-dist verify`. It packs the files again and runs the tests of this project on them.
3. Look at the result in `aisdlc-dist/target/dist`. There must be exactly three files.
4. Before you give the files to others, run the full build with all tests: `mvn -B clean install`.

### Raise the version

Do this for each release. A developer who already runs a version cannot install other files under the same number: the setup refuses to replace the jar that is running.

1. In the folder `framework` run `java NewVersion.java 0.2.0`. It sets the version in every `pom.xml`, `release` in `platform/compatibility.yaml` and `version` in `platform/plugin/plugin.json`, and prints each change. It needs no network.
2. Run `mvn -B clean install`. Do not leave out `clean`: files of the old version beside the new ones fail `DistArtefactsTest`. `CompatibilityYamlTest` fails when the three places differ.
3. Run `pwsh -File platform/guards/Test-Guard.ps1`. You need it only after a change to the guard script or its cases. The build in step 2 fails then and says so.
4. Commit, set a tag, and copy the three files into the folder that developers install from. Remove the old files there first: the setup accepts one version in a folder. Developers then run `aisdlc update --from <folder>`.

### Put a new folder into the platform zip

1. Create it under `platform`.
2. Add an `include` line to `src/assembly/platform-zip.xml`. Without it the folder works in the tests of other modules, which read `platform` directly, but is missing after an installation.
3. Add its name to `PLATFORM_PARTS` in `DistArtefactsTest`. The test compares the zip with the folder on disk, file by file.
4. Read it in the code through `Locations.platformFile` of `aisdlc-core`. This finds it in the source folder and in an installation.

## Do not break

- The names of the three files. The setup in `aisdlc-install` (`VersionSource`) finds them by these patterns and reads the version from the name of the zip.
- `platform.yaml` lies at the root of the zip, with no folder above it. The setup refuses a zip where it is missing there.
- The same version in all three files. They are tested only together, and an update without the UI jar is refused.
- The exclusions at the two dependencies in `aisdlc-dist/pom.xml`. Both jars already hold their libraries.
- The tool jar holds no Spring and no Copilot SDK, and the UI jar holds no Copilot engine. `UiJarDistArtefactsTest` checks both.
- The folder is the only way out of this build. `aisdlc update --version` looks for the files in a Maven feed, under the names in `MavenFeed`, but nothing here publishes them there.
