ALTER TABLE hand_photo_diagnostics
    DROP CONSTRAINT hand_photo_diagnostics_status_check,
    ADD CONSTRAINT hand_photo_diagnostics_status_check
        CHECK (status IN ('PENDING', 'INCOMPLETE', 'CONFIRMED', 'CORRECTED', 'FAILED', 'DISCARDED')),
    ADD CONSTRAINT hand_photo_diagnostics_confirmation_check
        CHECK (status <> 'CONFIRMED' OR confirmed_hand IS NOT NULL);

UPDATE hand_photo_diagnostics
SET expires_at = captured_at + INTERVAL '720 hours'
WHERE status = 'PENDING';
