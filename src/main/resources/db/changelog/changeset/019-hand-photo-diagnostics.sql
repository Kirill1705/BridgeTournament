CREATE TABLE hand_photo_diagnostics (
    request_id UUID PRIMARY KEY,
    captured_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(12) NOT NULL CHECK (status IN ('PENDING', 'INCOMPLETE', 'CORRECTED')),
    photo_path TEXT NOT NULL,
    prediction JSONB NOT NULL,
    confirmed_hand TEXT,
    corrections JSONB,
    CHECK ((confirmed_hand IS NULL) = (corrections IS NULL)),
    CHECK (status <> 'CORRECTED' OR confirmed_hand IS NOT NULL)
);

CREATE INDEX hand_photo_diagnostics_expiry ON hand_photo_diagnostics (expires_at);
