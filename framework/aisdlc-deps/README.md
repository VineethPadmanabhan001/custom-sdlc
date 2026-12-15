# aisdlc-deps

It lists the company's own libraries that a service rests on, with their code or their public methods, so that agents use what exists instead of guessing.

## What it does

- Asks Maven for the service's resolved dependencies (`dependency:tree`). It keeps those whose group starts with a prefix from the setting `deps.internalGroups`, for example `com.acme.`.
- Follows the parent POMs and the imported BOMs that are internal too, from the service's root POM and from each internal artifact. A BOM is a POM that only fixes the versions of other artifacts.
- Gets the API of each internal library: its sources jar, unpacked. When there is none, it lists the public classes and methods with `javap`, a tool of the JDK.
- Stops at `deps.maxDepth` steps from the service and at `deps.maxArtifacts` artifacts, the nearest first. The map names what was cut and what could not be found.
- Writes the map twice: `.aisdlc/local/deps.md` for agents and people, `.aisdlc/local/deps.json` for the tool. The unpacked sources go to `cache\deps` in the user home, aisdlc's own folder on the developer's machine, so a release is fetched only once.
- Searches the unpacked files and gives single lines with their place, never whole files.
- It does not read the parents and BOMs of the service's module POMs, POM profiles or plugins. The dependencies of all modules are in the tree.

## Where it sits

- **Uses:** `aisdlc-core`, `aisdlc-docs`
- **Used by:** `aisdlc-cli`, `aisdlc-engine`, `aisdlc-probe`
- **Commands:** `aisdlc deps map`, `aisdlc deps show`, `aisdlc deps find`
- **Main outside library:** picocli (the command line). Zip files and POMs are read with the JDK.

## Start reading here

| Class | What it is |
|---|---|
| `DepsMap` | The build of the map from start to end, and the types of its result. Read its Javadoc first. |
| `DependencyTree` | Runs `dependency:tree` and reads its text. |
| `Pom` | What is read from one POM: coordinates, parent, properties, imported BOMs. |
| `Maven` | How Maven is found and run, and how one artifact is fetched. |
| `ApiCache` | The folder of one library: sources or signatures, and the record of what it holds. |
| `MapFiles` | Writes `deps.md` and `deps.json`, and reads `deps.json` back. |
| `DepsFind` | The search. |
| `DepsCommand` | The three commands. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-deps -am "-Dtest=aisdlc/deps/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- No test needs a network or a real Maven. `Fixture` plays Maven, with a small mirror in `src/test/resources/mirror`. The tests on signatures need a JDK with `javap`.
- The code reads the text of three programs: `dependency:tree` (`DependencyTree`), `mvn -v` (`Maven`) and `javap` (`ApiCache`). Look there first when a new Maven or JDK gives an empty map.
- The workflow builds the map by itself: `DepsSteps` in `aisdlc-engine` decides when. It builds again when a POM or `deps.internalGroups` changed, but not when another `deps` setting changed. Run `aisdlc deps map` after that.
- Check 19 of `aisdlc doctor --probe` (`DepsProbe` in `aisdlc-probe`) uses `Maven`, `DependencyTree` and `Pom` to find out what works on a machine, and writes `deps.api`.
- `Maven` repeats the rules of `MavenLocator` in `aisdlc-docs` for finding Maven and its local repository. Change both.
- Nothing cleans the cache. You can delete the folder `cache\deps` at any time; the next `aisdlc deps map` fills it again.

## Extend it

### Map more of your libraries

You need no Java for this.

1. Add the group prefix to `deps.internalGroups` in the team kit's `team.yaml`, or in a repo's `.aisdlc/config.yaml`. The list replaces the one of the level below. `com.acme.` with the dot matches `com.acme` and everything under it, but not `com.acmetools`.
2. If the map says that something was cut, raise `deps.maxDepth` or `deps.maxArtifacts` in the same file.
3. `deps.api` says how the API is read: `auto`, `sources` or `signatures`. Only the platform may set it.
4. Run `aisdlc deps map`, then `aisdlc deps show`. Look at the parts "Missing" and "Cut by the limits".

### Follow another kind of link, for example a BOM inside a profile

1. Read it in `Pom.parse` and add it to the record `Pom`. Extend `PartsTest`, as `aPomGivesItsCoordinatesParentPropertiesAndImportedBomsOnly` does.
2. Offer it in `links` of the inner class `Walk` in `DepsMap`, as the imported BOMs are: only when its group is internal, one step further out, with its version resolved through the chain of parents. The limits, the missing list and the check for repeats then work by themselves.
3. Only if it is a new kind of artifact: add it to `DepsMap.Kind` and to the counts in `Result.counts()`, and to what `DepsSteps` in `aisdlc-engine` records. `Kind.fromWord` reads a word it does not know as a dependency.
4. Add a POM with such a link to `src/test/resources/mirror`, and extend `theWalkMapsTheParentChainTheBomsAndTheDependenciesUnderThePrefixNearestFirst` in `DepsMapTest`.

### Add a fact about each library to the map

1. Add it to the record `DepsMap.Artifact` and fill it in `run` of the inner class `Walk`.
2. If it comes from the library's jar, add it to `ApiCache.Entry` too, and to `writeMeta` and `cached`. A release that is in the cache is not read again, so `cached` must accept a record without your value.
3. Write it in `line` and `json` of `MapFiles`, and read it in `fromJson`. Text from a library goes through `DepsMap.clean` first.
4. Raise `DepsMap.SCHEMA` only when an old `deps.json` would be read wrongly. A file with another number counts as no map, and the next build replaces it.
5. Extend `theMapHasAHeaderWithThePomHashAndTimeAndOneLinePerArtifact` and `theJsonHoldsTheSameAndReadGivesItBack` in `DepsMapTest`.

### Let `deps find` search another kind of file

1. Add the file ending to `KEPT` in `ApiCache`. The unpacking and the search both use this list.
2. Extend `aLibraryWithASourcesJarIsUnpackedTextOnlyWithItsReadmeLineAndTopLevelPackages` in `DepsMapTest`.
3. Tell users to delete `cache\deps`. Releases that are already unpacked are not unpacked again.

## Do not break

- **A build never throws because of Maven.** It returns a failed or partial map that keeps what it found. The map is a help, so it must never stop a feature.
- **Nothing from a jar lands outside its folder.** `ApiCache.safeName` refuses such names, and `DepsMapTest` tries each kind. A jar is foreign input.
- **POMs are read with document types and external entities off.** Otherwise a POM could make the parser read local files.
- **All traffic is Maven's.** This module opens no connection, so the mirror's rules hold.
- **No argument with a character the Windows command shell acts on reaches `mvnw.cmd`.** `Maven.run` refuses it.
- **Without `deps.internalGroups` nothing runs and nothing is written.** A team that does not use the map must not notice it.
