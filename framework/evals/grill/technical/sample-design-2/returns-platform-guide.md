# Returns team: platform guide

What the returns team's services use from the platform. The tech lead keeps this page up to date.

## Platform services

- The token service gives each service the access tokens it needs to call another service.
- The audit service keeps a record of each change to a customer's order.

## Data stores

- Our services keep their data in the shared PostgreSQL cluster `returns-db`.
- A new table needs a Flyway migration in the service's repo and a review by the DBA team.

## Links to documents

- A link to a document that shows personal data, such as a name or an address, expires within 15 minutes.
- Such a link is signed for one caller, and it opens once.
