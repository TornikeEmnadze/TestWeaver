# Order requirements
Submitting an order creates a PENDING order with its items and customer email, returning HTTP 201 and its integer id.
Inspecting an order requires its id and returns its current state.
Dispatch changes the stored order status to DISPATCHED and returns HTTP 200.
Deleting an order returns HTTP 204 and removes it from the database.
