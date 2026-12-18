-- card-vault's tables. `cards` holds the only copy of a card number outside the customer's browser: encrypted, and for
-- minutes. A row without its number is kept for a while as a record of what the token was used for.

CREATE TABLE cards (
    token             text PRIMARY KEY,                  -- tok_...: what everyone else holds; good for one charge
    merchant_id       text NOT NULL,                     -- the only merchant who may use it
    brand             text NOT NULL,
    last4             text NOT NULL CHECK (length(last4) = 4),
    exp_month         int NOT NULL,
    exp_year          int NOT NULL,
    number_ciphertext bytea,                             -- AES-GCM, bound to the token; null once erased
    number_nonce      bytea,
    data_key_id       text NOT NULL,                     -- which data key encrypted it
    created_at        timestamptz NOT NULL DEFAULT now(),
    used_at           timestamptz,                       -- spent: a charge took it, whatever came of it
    reference         text,                              -- that charge's tx_...
    erased_at         timestamptz,
    CHECK ((number_ciphertext IS NULL) = (number_nonce IS NULL)),
    CHECK ((number_ciphertext IS NULL) = (erased_at IS NOT NULL))
    -- No CVC column: it may not be stored, so it is checked for its shape and dropped.
);
CREATE INDEX cards_with_number ON cards (created_at) WHERE number_ciphertext IS NOT NULL;   -- what the sweeper erases
CREATE INDEX cards_erased ON cards (erased_at) WHERE erased_at IS NOT NULL;                 -- and what it deletes

-- The key pair browsers encrypt cards with. The private half is encrypted with the data key. Made once and kept across
-- restarts: a customer may be typing a card while we restart.
CREATE TABLE encryption_keys (
    id                 text PRIMARY KEY,                 -- key_...: what an encrypted card names
    public_key         bytea NOT NULL,                   -- X.509 SubjectPublicKeyInfo (DER)
    private_ciphertext bytea NOT NULL,                   -- PKCS#8 (DER), AES-GCM
    private_nonce      bytea NOT NULL,
    data_key_id        text NOT NULL,
    created_at         timestamptz NOT NULL DEFAULT now()
);
