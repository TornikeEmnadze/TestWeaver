# Catalog HTTP contract

GET /isbn/{isbn}.json returns JSON with a nonempty title and a key such as /books/OL7353617M. Other metadata is ignored. Redirects are followed only within the configured origin, with a limit of two.

| Local stub ISBN | Response |
| --- | --- |
| 9780140328721 | Matilda, /books/OL7353617M |
| 0000000000001 | Response after 3 seconds; exceeds the demo timeout |
| 0000000000002 | 404 |
| 0000000000003 | 200 with missing required metadata |
| 0000000000004 | 503 |

Live mode is reserved for low-volume manual checks. Configure an identifying User-Agent with contact details when available. Do not run evaluation, timeout injection or load tests against the public service. See [Open Library API guidance](https://openlibrary.org/developers/api).
