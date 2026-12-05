-- users address + phone get encrypted at rest (EncryptedStringConverter), ciphertext is longer than plaintext.
-- 20 char phone becomes 67 chars encrypted, so VARCHAR(20) from V5 would fail on save.
-- TEXT has no length limit. existing values stay as they are, V10 encrypts them.
ALTER TABLE users
    ALTER COLUMN phone       TYPE TEXT,
    ALTER COLUMN street      TYPE TEXT,
    ALTER COLUMN postal_code TYPE TEXT,
    ALTER COLUMN city        TYPE TEXT;
