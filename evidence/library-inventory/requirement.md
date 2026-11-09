# Inventory requirement

These are unchanged lines 4–5 from [the library business rules](../../fixtures/library-context/business-rules.md#L4):

> importBook looks up a 13-digit ISBN over HTTP and stores the vendor key and title. First import creates one total copy and one available copy.
>
> borrowBook requires an existing member and imported book, produces loanId, creates an ACTIVE loan and atomically decrements available copies by one.

One available copy after import, followed by a successful borrow, implies zero available copies. The maintained scenario checks this through the approved `book-by-id` mapping. The intentionally defective service omits the decrement.

Source document SHA-256: `d171185dad49fc45d95e965a9ca0be0a81b17c4689156800cc55f3a1498f7d55`. The full scenario cites this document as `library-rules`; the exact source locator is retained in its `sourceRefs` array.
