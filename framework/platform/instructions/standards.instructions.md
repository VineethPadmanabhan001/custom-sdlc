---
applyTo: "**/*.java,**/pom.xml"
---
# aisdlc engineering standards

These are the engineering defaults for a Spring Boot service. They apply unless the repository says otherwise. **A more specific level wins on conflict.**

## Stack

- Java 25, Spring Boot 4, JUnit 6 with AssertJ.
- Build with the Maven wrapper, on the internal mirror only. Add no repository.
- Let the Spring Boot parent manage the versions it manages. Do not pin them again.

## Code

- Validate input at the edge. Return problem details (RFC 9457) for errors.
- Log no personal or secret data. Do not leak internals in an error body.
- Name things as the contract and the design name them.
- Keep methods and classes small, with one reason to change. Prefer constructor injection and immutable values.
- Do not catch an exception to hide it. Handle it, or let it reach the error handler.
- Set a timeout on every call to another system.

## Tests

- Keep tests fast and independent. Test the behaviour, not the framework.
- Name a test for what it shows. One behaviour in each test.
- Do not depend on test order, the clock or the network. Use a fixed clock and a local stub for another system.
- Check the response status, the body and the headers that the contract documents, for every documented response.
