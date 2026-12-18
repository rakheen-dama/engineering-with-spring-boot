-- What the network said when a comparison of the books last had this one asked about again. A difference that stays is
-- for a person: it isn't asked about until the network says something else.
ALTER TABLE top_ups   ADD COLUMN asked_about text;
ALTER TABLE cash_outs ADD COLUMN asked_about text;
