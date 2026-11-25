# Order architecture
The order API stores status in PostgreSQL. Dispatch commits the status change before the HTTP response.
submitOrder produces orderId. inspectOrder, dispatchOrder and deleteOrder require that orderId.
The order-state database mapping verifies stored status. order-count verifies deletion.
