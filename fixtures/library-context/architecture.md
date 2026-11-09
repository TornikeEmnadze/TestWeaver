# Demo Library

The Spring Boot API writes members, books and loans to its own PostgreSQL database. A BookCatalogClient makes HTTP ISBN lookups before opening an import transaction. ISBN uniqueness handles concurrent imports. Borrow/return transactions lock the book row before changing stock.

Automated runs use the catalog stub. Live mode points CATALOG_URL at https://openlibrary.org and uses the same response mapping; same-origin edition redirects are allowed. Requests have timeouts and at most one retry for timeouts/5xx responses. Successful lookups are cached in process (up to 100 ISBNs).

The worker supplies a run UUID and handles cleanup using a fixture token. Generated tests receive a separate read-only PostgreSQL login. They receive neither fixture credentials nor platform/Neo4j credentials.
