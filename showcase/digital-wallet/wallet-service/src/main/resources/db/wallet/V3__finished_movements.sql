-- A finished movement takes no more entries, not even a set that cancels out: it would say that accounts took part which
-- didn't. Entries belong to the transaction that wrote their movement. xmin names it, and nothing ever updates a movement.
-- (A savepoint has a name of its own: a movement and its entries can't be written on two sides of one.)
CREATE OR REPLACE FUNCTION movement_adds_up() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    movement text;
    total    numeric;
BEGIN
    IF TG_TABLE_NAME = 'movements' THEN
        movement := NEW.id;
    ELSE
        movement := NEW.movement_id;
        PERFORM FROM movements WHERE id = movement AND xmin = pg_current_xact_id()::xid;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'movement % is finished and takes no more entries', movement
                USING ERRCODE = 'check_violation', CONSTRAINT = 'movement_is_finished';
        END IF;
    END IF;
    SELECT sum(amount) INTO total FROM entries WHERE movement_id = movement;
    IF total IS DISTINCT FROM 0 THEN
        RAISE EXCEPTION 'the entries of movement % don''t cancel out (%)', movement, coalesce(total::text, 'none')
            USING ERRCODE = 'check_violation', CONSTRAINT = 'movement_adds_up';
    END IF;
    RETURN NULL;
END $$;
