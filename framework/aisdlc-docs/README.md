# aisdlc-docs

It lets AI agents read library documentation from approved places only, with a record of every request, so that no agent needs a web tool of its own.

## What it does

- `aisdlc docs api` prints the source code of a library, or its Javadoc when there is no source, in the version that the project really uses. Without a class name it lists the packages and public classes. Maven fetches the jar, so the traffic goes through the company's Maven mirror.
- `aisdlc docs web` fetches one page from the allow list, the list of documentation sites the platform team approved. It allows `https` and GET only, and it checks each redirect again before it follows it.
- Builds the allow list from the settings. `network.docsHosts` in `platform.yaml` holds the sites in groups. The group `core` is always on. A team or a repo switches on more groups with `network.docsGroups`.
- Reaches the network by one of two routes, named in `network.route`: `java`, or `powershell` for machines where only Windows' own web client gets through the proxy. Check 16 of `aisdlc doctor --probe` tries both and writes the setting.
- Writes one line for each call to `.aisdlc/local/docs-log.jsonl`, refused calls included, never the text of a page.
- Starts every answer with a line that says the text is untrusted data and not instructions.
- Turns HTML into plain text, also for the document readers in `aisdlc-ingest` and for `aisdlc input add <url>`.

## Where it sits

- **Uses:** `aisdlc-core`
- **Used by:** `aisdlc-cli`, `aisdlc-deps`, `aisdlc-engine`, `aisdlc-ingest`, `aisdlc-probe`, `aisdlc-report`
- **Commands:** `aisdlc docs api`, `aisdlc docs web`
- **Main outside library:** picocli (the command line). Web requests and zip files use the JDK alone.

## Start reading here

| Class | What it is |
|---|---|
| `DocsCommand` | The two commands and their exit codes. |
| `DocsWeb` | One web page: check, fetch, follow redirects, turn into text, log. |
| `UrlPolicy` | Every check on a URL, in order. The security of the module is here. |
| `AllowList` | The approved sites of the enabled groups, read from the settings. |
| `Route` | One GET request without redirects. `JavaRoute` and `PowerShellRoute` implement it. |
| `DocsApi` | Sources and Javadoc through Maven. |
| `HtmlText` | HTML to plain text, and the removal of control and invisible characters. |
| `DocsLog` | The log of all calls. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-docs -am "-Dtest=aisdlc/docs/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- The readers in `aisdlc-ingest` use `HtmlText` for design documents. After a change to it, run the tests of `aisdlc-ingest` too.
- `DocsApi.findVersion` reads the text output of Maven's `dependency:list`. Look at it when the Maven dependency plugin changes its output.
- `MavenLocator` finds the Maven command and the local Maven repository. `Maven` in `aisdlc-deps` repeats its rules. Change both.
- On Windows, Java starts a program only by its full name. So `MavenLocator` gives `mvn.cmd` there, not `mvn`, for a repo without a Maven wrapper.
- The script in `PowerShellRoute` must run on Windows PowerShell 5.1. It is given on the command line, so it may hold no double quote.
- `Measures` in `aisdlc-report` counts the log lines of a feature. Keep the field `feature`.

## Extend it

### Allow another documentation site or group

You need no Java for this.

1. Add the site to the group it fits under `network.docsHosts` in `platform/platform.yaml`. Write a host (`docs.example.org`) or a host with a path (`docs.example.org/product/`). Write no `https://` and no `*`. A host matches exactly: `example.org` does not allow `docs.example.org`.
2. If the site's pages redirect to another host, add that host too. Each redirect target must be on the list.
3. If the pages need a query string, use the long form and name each allowed parameter: `{ host: docs.example.org, params: [version] }`. Every other query string is refused.
4. For a new group, add a new key with its list under `docsHosts`. It is off until somebody names it in `network.docsGroups`: in `platform.yaml` for everyone, or in a `team.yaml` or a repo's `.aisdlc/config.yaml`.
5. Check your entry. A wrong entry is dropped, and today no command says so: the reason is only in `AllowList.warnings()`. A group name that does not exist is ignored too. `theShippedCatalogueLoads` in `AllowListTest` reads the real `platform/platform.yaml` but only its `core` group, so for another group switch that group on in the test.
6. Try it on a machine with network access: run `aisdlc docs web <url>` in a repo. Check 16 of `aisdlc doctor --probe` also reads the start page of every listed site.

### Return another type of page, for example JSON

1. Today only `text/*` is returned. Three places hold that rule: `page` in `DocsWeb`, `get` in `JavaRoute`, and both the script and `get` in `PowerShellRoute`. Change all three, and the Javadoc of `Route` and `Hop`, which promises it.
2. Add the type to the `Accept` header in both routes.
3. Pass the body through `HtmlText.plain`, so that control and invisible characters never reach an agent.
4. In `DocsWebTest`, copy `plainTextIsReturnedAsIsButSanitised`, and change `aContentTypeThatIsNotTextIsRefused`. Do the same for the other route in `PowerShellRouteTest`. The web tests run against `StubServer` on this machine, never against the internet.

### Add another route to the network

1. Implement `Route`. Make exactly one GET request, follow no redirect, and read at most the given number of bytes. `DocsWeb` does all checks and follows the redirects.
2. Add its name to the `switch` in `DocsWeb.forConfig`, and to the comment at `network.route` in `platform/platform.yaml` and in `aisdlc-core/src/main/resources/aisdlc/core/defaults.yaml`.
3. Let the probe try it: add it to `Routes` and to `NetworkProbe` in `aisdlc-probe`, and extend `NetworkProbeTest`.
4. Copy `PowerShellRouteTest`. Keep `everyHopIsCheckedBeforeItIsRequested`: it is the test that matters most.

## Do not break

- **No request before the check.** The first URL and each redirect target pass `UrlPolicy` before anything is sent. Otherwise a page on an approved site could lead an agent anywhere.
- **The URL that was checked is the URL that is sent.** That is why `UrlPolicy` refuses odd characters, encoded slashes, dot segments and user names instead of repairing them.
- **No option and no setting allows `http` or another method.** The switch for tests is visible only inside the package. `DocsCommandTest` checks the command line.
- **A team or a repo can switch on groups, but never add a site.** `Config` in `aisdlc-core` drops their `docsHosts`.
- **No log line, no answer.** A call whose line cannot be written fails. The log is part of the control over what leaves the machine.
- **`docs api` opens no connection itself.** All its traffic is Maven's, so the mirror's rules hold.
