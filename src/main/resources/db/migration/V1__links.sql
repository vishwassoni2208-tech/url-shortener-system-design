CREATE TABLE links (
    code varchar(32) COLLATE "C" PRIMARY KEY,
    destination varchar(2048) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT current_timestamp,
    expires_at timestamptz,
    CONSTRAINT code_format CHECK (code ~ '^[a-zA-Z0-9_-]{3,32}$'),
    CONSTRAINT web_destination CHECK (destination ~ '^https?://[^[:space:]]+$'),
    CONSTRAINT valid_expiration CHECK (expires_at IS NULL OR expires_at > created_at)
);

CREATE INDEX links_expiration ON links (expires_at) WHERE expires_at IS NOT NULL;
