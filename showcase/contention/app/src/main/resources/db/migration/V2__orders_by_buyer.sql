-- A buyer's orders are read newest first, a page at a time, and My tickets asks for the paid ones only: however many
-- checkouts came to nothing since, they must not be read through. Order ids are UUIDv7, so id order is time order.
DROP INDEX orders_by_buyer;
CREATE INDEX orders_by_buyer ON orders (buyer, id DESC);
CREATE INDEX paid_orders_by_buyer ON orders (buyer, id DESC) WHERE status = 'paid';
