# Library workflow v1
Each request supplies an X-Test-Run-Id UUID. Members, books and loans belong to that run; other runs cannot access them.
createMember creates a synthetic member and returns memberId before borrowing.
importBook looks up a 13-digit ISBN over HTTP and stores the vendor key and title. First import creates one total copy and one available copy.
borrowBook requires an existing member and imported book, produces loanId, creates an ACTIVE loan and atomically decrements available copies by one.
returnLoan requires loanId from borrowBook, changes ACTIVE to RETURNED and restores one available copy atomically.
Repeated borrow requests with the same Idempotency-Key and payload return the same loan without another inventory change. Conflicting reuse returns 409.
Returning an already RETURNED loan succeeds without changing inventory again.
Borrowing with zero available copies returns 409 and creates no loan. A member cannot have two active loans for the same book.
Available copies remain between zero and total copies, including concurrent requests.
Reimporting the same ISBN in a run returns the same book and does not add stock or a duplicate row. An ISBN owned by another run returns 409.
Catalog timeout returns 504 and leaves no book row. Missing catalog books return 404; malformed payloads and other upstream errors return 502.
The deterministic catalog fixture for ISBN 9780140328721 returns title Matilda and vendor key /books/OL7353617M.
The automated timeout fixture uses ISBN 0000000000001. It is only used against the local catalog stub.
Approved DB checks read books and loans by ID or ISBN and always restrict rows to the current run. Fixture cleanup removes only that run's rows.
