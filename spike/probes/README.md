# Spike probes: checks 10, 16 and 17

These are small programs to carry to the VDI and run by hand. They check three assumptions from section 9 of `design.md` before the build starts.

| Check | Folder | Question |
|---|---|---|
| 10 | `poi-probe/` | Does Apache POI read the sample `.docx`, and a real Confluence export? |
| 16 | `net-probe/` | Can the jar reach the Maven mirror and the documentation sites through the proxy? |
| 17 | `validator-probe/` | Does `swagger-request-validator` work with Spring Boot 4 and Java 25? |

General rules for all three:

- Run them on the VDI. Results from the personal laptop say nothing about the VDI.
- Tools run on Java 17 or newer. The validator probe needs JDK 25.
- Use Windows PowerShell 5.1. Use `;` between commands, not `&&`.
- Run the scripts the way your company allows. Never add `-ExecutionPolicy Bypass` and never use `Unblock-File`: security tools watch for both. If the execution policy blocks a script, write that down (it matters for check 7) and run the Java probe only.
- Maven must go through the internal mirror only. Do not add repositories.
- The version numbers in the POM files are best guesses. Each one sits in a property with the comment "set to the version the internal mirror serves". If Maven says it cannot find a version, change that property to one the mirror has.
- Every probe writes its results under its own `out\` folder. Keep those files on the VDI. Copy only the results, versions and short notes into `..\results.md`, without host names, user names or company code (see `..\README.md`, "Ground rules").
- Nothing here contains names, e-mail addresses or company names. Keep it that way when you paste results.

---

## Check 10: Apache POI reads the Word file (`poi-probe/`)

**What it checks.** The ingest step needs headings, lists, tables, images and comments from a Word file. The probe reads one file and prints what POI sees. It also tells you early if the file is not a real `.docx` (open question Q-024: a Confluence "Export to Word" file may be an HTML file with a Word name).

### Steps

1. Open PowerShell 5.1. Go to the folder:

   ```powershell
   cd <repo>\spike\probes\poi-probe
   ```

2. Build it through the mirror. This makes `target\poi-probe.jar`.

   ```powershell
   mvn -q package
   ```

3. Run it on the sample file. The path is an argument. The default is `..\..\..\docs\sample-design\order-status-api-design.docx`, which works if the whole repo is on the VDI.

   ```powershell
   java -jar target\poi-probe.jar ..\..\..\docs\sample-design\order-status-api-design.docx
   ```

   If the sample file is somewhere else, give its full path. An optional second argument is the output folder (default `out`).

4. Read the output. It lists:
   - the format found from the first bytes;
   - the headings, each with its level (`H0` is the document title style);
   - the list items;
   - the tables, each with rows, columns and the first row;
   - the images, which it saves in `out\images\`;
   - the comments, with their text.

   The same text is saved in `out\poi-report-<file name>.txt`.

5. Compare with the file. Open the `.docx` in Word. For the sample, the file holds about: 1 title, 8 level-1 headings, 4 level-2 headings, 7 tables and 1 image, and no comments. It has 17 paragraphs in the "List Paragraph" style; the probe may count a different number if some sit inside tables. Check that every heading and table you can see in Word is in the report.

6. **A real Confluence export.** When you have one:
   1. In Confluence, open a design page and use "Export to Word". Save the file.
   2. Add a comment or two on the page first if you want to test comments.
   3. Run step 3 on that file.
   4. If the probe says it is not OOXML, record what it says. It names the kind (`MIME-Version` or `<html` means a Word HTML export). Then open the file in Word, use Save As `.docx`, and run the probe on the re-saved file. Record both results.

### What to record

- The format line for the sample and for the Confluence file.
- The counts: headings, list items, tables, images, comments.
- Anything in Word that is missing from the report, or the other way round.
- The whole `out\poi-report-*.txt` file for each input.

### What counts as a pass

- The sample file: format is OOXML, and the headings, tables and image match what Word shows.
- The Confluence export (when available): the same, with comments listed. If it is not OOXML, that is the answer to Q-024. Check 10 then passes only through the fallback below.

### If it fails

Use the fallback in section 9: add the Word re-save path (`--via-word`) to the ingest step. The developer opens the export in Word and saves it as `.docx`, and the jar reads that file.

---

## Check 16: network reach (`net-probe/`)

**The probe only contacts the Maven mirror and the catalogue sites. Those are allowed destinations (D-047). Check `targets.txt` before you run it.** No request goes to any other site, and redirects are followed only to hosts that appear in `targets.txt`.

**What it checks.** Whether the jar can fetch from the mirror and the documentation sites through the corporate proxy with your Windows sign-in, and whether each catalogue page comes back as readable text.

The folder holds:

- `NetProbe.java`: Java only, no build. Tries each target two ways: (a) `java.net.http.HttpClient` with the system proxy, and (b) `HttpURLConnection` with `-Djava.net.useSystemProxies=true`.
- `net-probe.ps1`: the same targets with `Invoke-WebRequest -UseDefaultCredentials -UseBasicParsing`. This is the design fallback.
- `targets.txt`: the Maven mirror (a placeholder you fill in) and one page for each of the 45 hosts in Appendix A, once each.

Each try records: status code, final URL after redirects, the redirect hops, content type, byte count, the first 200 characters of visible text (after a crude HTML-to-text), and the full error if there is one. Requests are GET only, with no query strings.

### 16a. Does the proxy block sites outside the allowed destinations?

Ask the network team whether the proxy blocks sites outside the allowed destinations, and record their answer. No test request is sent.

### 16b. Does the jar reach the mirror and the documentation sites?

1. Open `net-probe\targets.txt`. Read it. Replace the first line's `https://FILL-IN-MIRROR-URL/` with the base URL of your Maven mirror (the `url` in the mirror section of your Maven `settings.xml`). Keep the tag `maven-mirror` after it. If you leave the placeholder, that line is skipped.

2. Go to the folder:

   ```powershell
   cd <repo>\spike\probes\net-probe
   ```

3. Run the Java probe:

   ```powershell
   java -Djava.net.useSystemProxies=true NetProbe.java
   ```

   It prints one line per try, then writes `out\net-probe-java.txt` (full detail) and `out\net-probe-java.tsv` (one line per try). Options: `--targets <file>`, `--out <folder>`, `--only httpclient` or `--only urlconnection`.

4. Look at the results. Rows tagged `maven-mirror` matter most.
   - `OK`: reached, with readable text.
   - `LOW-TEXT`: reached, but fewer than 200 readable characters. The page is probably built by script.
   - `FAIL (HTTP 407 ...)`: the proxy wants a sign-in that this way of fetching did not give.
   - `FAIL (error)`: read the error and the hint line.

5. **Proxy sign-in (NTLM or Kerberos).**
   - Way (b), `HttpURLConnection`, can answer an NTLM proxy with the signed-in Windows user's credentials on Windows. This is why the probe asks for the system proxy.
   - Way (a), `HttpClient`, I believe has no built-in NTLM or Negotiate support. So way (a) may return 407 where way (b) passes. That is useful to know: the jar should then use `HttpURLConnection`. The probe will show which is true here.
   - The JDK can refuse some sign-in schemes inside an HTTPS tunnel. The setting is `jdk.http.auth.tunneling.disabledSchemes`. In the JDK's own `conf\net.properties` the default lists only `Basic`, so NTLM should be allowed. The probe prints the value it finds under ENVIRONMENT. If a way fails with `Unable to tunnel through proxy ... 407`, run again with the setting cleared:

     ```powershell
     java -Djava.net.useSystemProxies=true -Djdk.http.auth.tunneling.disabledSchemes= -Djdk.http.auth.proxying.disabledSchemes= NetProbe.java
     ```

     Record whether that changed the result. Only clear it if it is needed. A proxy that accepts only Basic would need a password, not the Windows sign-in.
   - The proxy settings Java can read are the static ones in Windows (what the Windows user proxy settings show). I am not sure Java handles an automatic configuration script (PAC). If the probe says `DIRECT` for the proxy but your browser uses a PAC file, that is the reason. Record it.

6. **Custom CA.** If errors say `PKIX path building failed` or `SSLHandshakeException`, Java does not trust the proxy's or the site's certificate. Two ways to fix it, for any `java` command above:
   - Use the Windows certificate store:

     ```powershell
     java -Djava.net.useSystemProxies=true -Djavax.net.ssl.trustStoreType=Windows-ROOT -Djavax.net.ssl.trustStore=NONE NetProbe.java
     ```

     The `Windows-ROOT` store type comes from the JDK's Windows provider (SunMSCAPI). I believe it exists in Java 17 and later, but I could not check it here. Test it first: `keytool -list -storetype Windows-ROOT` should list certificates. I am not sure which of the machine and user stores it reads, so check that your company CA appears in that list.
   - Or import the company CA file into a trust store of your own and point Java at it:

     ```powershell
     keytool -importcert -trustcacerts -alias corp-ca -file <ca-file>.cer -keystore corp-truststore.p12 -storetype PKCS12
     java -Djava.net.useSystemProxies=true -Djavax.net.ssl.trustStore=corp-truststore.p12 -Djavax.net.ssl.trustStorePassword=<password> NetProbe.java
     ```

     A trust store given this way replaces Java's own list of public CAs. That is fine if the proxy re-signs all traffic with the company CA. If not, import the CA into a copy of the JDK's `conf\security\cacerts` instead.
   - To pass these flags to every Java program, set the `JAVA_TOOL_OPTIONS` environment variable. The probe prints it under ENVIRONMENT.

7. **The PowerShell fallback.** Run this if Java cannot pass the proxy, and also once anyway to compare:

   ```powershell
   powershell.exe -NoProfile -File .\net-probe.ps1
   ```

   If the execution policy refuses the script, record that and skip this step. Do not bypass the policy.

   It writes `out\net-probe-ps.txt` and `out\net-probe-ps.tsv` in the same format. It uses the Windows certificate store and your sign-in without extra flags. The script follows redirects by hand, so each hop is recorded.

### 16c. Which web tools does Copilot CLI 1.0.96 have?

This is a by-hand step in the CLI, and it sends no request. It is in `..\cli\README.md`, under check 16c.

### 16d. Does one page from every catalogue site come back as readable text?

1. Open `out\net-probe-java.tsv` (or the `.ps1` one) in a text editor or Excel.
2. For each of the 45 hosts, find its row. A row is good when the verdict is `OK`.
3. For every `LOW-TEXT` row, open `out\net-probe-java.txt`, find the `TEXT_200` line and look at what came back. A page with a few words of menu text is not readable.
4. For every `FAIL (HTTP 404)` row, the page I picked is wrong. Edit `targets.txt` to another stable page on the same host, and run again for that host.
5. Note any row whose final URL is on a host other than the one asked for. The line `REDIRECTS` shows the hops. A redirect to a host not in `targets.txt` is recorded as an error and not followed. That tells you the allow list must list that host too (N-14).

### What to record

- The answer from the network team (16a).
- For the mirror: the status and verdict for each way, and what was needed (system proxies, cleared tunneling setting, trust store).
- A list of catalogue hosts that did not come back as `OK`, with the reason.
- The tool names from 16c.
- Whether way (a) and way (b) differ.
- The files in `out\`.

### What counts as a pass

- At least one way in Java (the one the jar will use) gets `OK` for the mirror, with the Windows sign-in and no password typed.
- Every catalogue host is `OK` through the same way, or is on the list to drop or replace.
- The tool names are recorded.

### If it fails

- **Java cannot pass the proxy:** the jar fetches through PowerShell 5.1 (`Invoke-WebRequest -UseDefaultCredentials`). Run `net-probe.ps1` to prove that route works.
- **A site returns no readable text:** drop it from the catalogue or replace it with another official site.

---

## Check 17: `swagger-request-validator` with Spring Boot 4 and Java 25 (`validator-probe/`)

**What it checks.** Contract tests (DD-22) need a validator that checks a response against the OpenAPI file. This is a ten-line test against the sample contract.

The folder holds:

- a Maven project with the Spring Boot 4 parent (`4.0.7` as a guess) and Java 25;
- `src/test/resources/openapi/orders-api.yaml`, a copy of `docs\sample-design\contract\orders-api.yaml`;
- `OrderController`, one GET operation (`getOrderStatus`). An order number that starts with `BAD` returns a broken body: `createdAt` is missing and `status` is a number;
- `OrderContractMockMvcTest` (Atlassian's `swagger-request-validator-mockmvc`): one test where the response must match the contract, and one where it breaks the contract and the validator must catch it;
- `OrderContractCoreTest`: the fallback sketched as a test. It uses MockMvc to make the call and the validator core (`swagger-request-validator-core`) to judge it.

**JUnit.** The Boot 4 parent manages JUnit. At Boot 4.0.7 that is JUnit Jupiter 6.0.3, so the tests use JUnit 6, the team's standard. The POM sets no JUnit version. If you change the Boot version, run `mvn dependency:tree` and note which JUnit you got.

**A doubt to check.** I suspect the MockMvc module may not work with Spring Boot 4, which brings Spring Framework 7 and Jackson 3. The module was built for Spring Framework 6, and I could not check it here. Things that could break: a changed MockMvc class or method (a `NoSuchMethodError` or `ClassNotFoundException` at test time), the Servlet API (Boot 4 uses Jakarta Servlet 6.1; very old versions of the module use `javax`), or the validator's Jackson 2 libraries clashing with Boot's managed ones. If the MockMvc test fails with a link error, that is the answer: it does not support Boot 4. Then use the fallback below.

The probe avoids Spring Boot test slices on purpose. It uses plain `MockMvcBuilders.standaloneSetup`, so a change in Boot 4's test packages does not hide the real question.

### Steps

1. Make sure `java -version` shows JDK 25 and `mvn -v` uses it.

2. Go to the folder:

   ```powershell
   cd <repo>\spike\probes\validator-probe
   ```

3. Run both test classes through the mirror:

   ```powershell
   mvn -q test
   ```

   If you want a jar build too, run `mvn -q package`.

4. Read the result. `-q` prints nothing when all tests pass. Failures are in the console and in `target\surefire-reports\`. Each "breaks the contract" test prints a line that starts with `VALIDATOR SAID:`. Copy that text.

5. If the MockMvc class does not compile or fails with a link error, run only the core module:

   ```powershell
   mvn -q test -Dprobe=core
   ```

   This drops the MockMvc dependency and leaves out the MockMvc test class.

6. Run `mvn -q dependency:tree` and save the output. Record the versions of Spring Framework, Jackson, JUnit and the validator.

### What to record

- The Boot, Spring Framework, JUnit and validator versions.
- The result of `mvn -q test`: which tests passed, which failed, and the error.
- The `VALIDATOR SAID:` lines. The message for the broken response should name `createdAt` and the wrong type of `status`.
- Whether `-Dprobe=core` passes.
- The Java version used.

### What counts as a pass

- Both MockMvc tests pass: the matching response is accepted, and the broken response is caught.
- That means `swagger-request-validator-mockmvc` works with Spring Boot 4 and Java 25. It also means the contract tests in DD-22 can use it as it is.
- If only `-Dprobe=core` passes, the core module works and the MockMvc module does not. The design can go ahead with the fallback.

### If it fails

Use the fallback in section 9. A thin adapter of our own calls the validator's core, which does not depend on Spring. `OrderContractCoreTest` is the sketch:

1. MockMvc makes the call, as in any test.
2. The adapter copies the request path and headers into a `SimpleRequest`, and the status, content type and body into a `SimpleResponse`.
3. `OpenApiInteractionValidator.validate(request, response)` returns a report. The test fails when `report.hasErrors()` is true.

If the core module also fails on Java 25 or Boot 4's libraries, record the error. The next step would be a different validator, and that needs a new design decision.

---

## Where each check's design text is

- Check 10: section 9, row 10; ingest in section 4.5.
- Check 16: section 9, row 16; DD-15 and DD-21; catalogue in Appendix A.
- Check 17: section 9, row 17; DD-22.
