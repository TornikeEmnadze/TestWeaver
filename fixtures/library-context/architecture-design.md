# Library feature design

This design describes the implemented deterministic library demo. Read it with openapi.json and business-rules.md. Operation IDs refer to that OpenAPI contract. It does not introduce new API operations or database mappings.

## Book import

importBook calls the external catalog HTTP service using the supplied ISBN before inserting a book. The default environment replaces the public catalog with vendor-stub. A successful first import stores the title and vendor key with totalCopies=1 and availableCopies=1. book-by-id can check those persisted fields.

Catalog timeouts return HTTP 504 and must leave no book row. book-count-by-isbn verifies this absence. Catalog lookup failure must not be converted into a successful import. The named deterministic timeout ISBN is 0000000000001; it is a local stub fixture, not a public-catalog test.

## Borrow transaction

borrowBook requires memberId from createMember and bookId from importBook. It produces loanId. Member and book must belong to the current test run. A successful initial borrow changes availableCopies from 1 to 0 and creates an ACTIVE loan within one database transaction. book-by-id and loan-by-id inspect the effects.

The same Idempotency-Key and payload return the existing loan without another inventory update. A conflicting payload using that key returns HTTP 409. Database constraints and transaction handling prevent a second active loan for the same member/book. Tests must distinguish first execution from a repeated request when asserting stock changes.

## Return transaction

returnLoan requires loanId from borrowBook. It changes the ACTIVE loan to RETURNED and restores one available copy in the same transaction. Repeating the return leaves stock unchanged. loan-by-id verifies the loan state; book-by-id verifies availableCopies. The inventory invariant is 0 <= availableCopies <= totalCopies.

## Data and execution boundaries

The demo library owns members, books and loans in its PostgreSQL database. TestWeaver's platform database stores documents, graph snapshots, scenarios and results; generated assertions must not use it as the system-under-test database. Generated queries use the assertion account and filter rows by the run UUID. Cleanup removes that run's rows after execution.

There is no queue or eventual-consistency mechanism in this demo. Bounded polling is available in the test contract for future asynchronous designs, but it must not conceal a missing transaction update. No behavior should be inferred from a diagram arrow alone when response, timing or failure semantics are unspecified.

```mermaid
sequenceDiagram
    participant T as Generated test
    participant A as Library API
    participant V as Catalog HTTP service
    participant D as Library PostgreSQL
    T->>A: importBook(isbn)
    A->>V: catalog lookup
    V-->>A: title and vendor key
    A->>D: persist book with one available copy
    A-->>T: bookId
    T->>A: createMember(name)
    A->>D: persist member
    A-->>T: memberId
    T->>A: borrowBook(memberId, bookId, key)
    A->>D: transaction creates ACTIVE loan and decrements stock
    A-->>T: loanId
    T->>D: named assertions on stock and loan
    T->>A: returnLoan(loanId)
    A->>D: transaction marks RETURNED and restores stock
    T->>D: named assertions on returned state
```
