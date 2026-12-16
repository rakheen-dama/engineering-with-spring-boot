-- card-vault's tables: the only place a card number is stored, and never in plain text.
CREATE TABLE cards (
    token          text PRIMARY KEY,           -- tok_...: what every other service and the merchant hold
    merchant_id    text NOT NULL,
    pan_ciphertext bytea NOT NULL,             -- AES-256-GCM
    pan_nonce      bytea NOT NULL,
    last4          text NOT NULL,
    brand          text NOT NULL,
    exp_month      int NOT NULL,
    exp_year       int NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now()
    -- No CVC column: the card security code may not be stored after authorization (PCI DSS requirement 3.3.1.2).
);

-- The key pair browsers encrypt card fields with (episode 3's encrypted-fields option). The private half is
-- encrypted with the data key; it's created once and kept across restarts, since browsers may hold the public half.
CREATE TABLE encryption_keys (
    id                 text PRIMARY KEY,
    public_key         bytea NOT NULL,          -- X.509 SubjectPublicKeyInfo (DER)
    private_ciphertext bytea NOT NULL,          -- PKCS#8 (DER), AES-256-GCM
    private_nonce      bytea NOT NULL,
    created_at         timestamptz NOT NULL DEFAULT now()
);
