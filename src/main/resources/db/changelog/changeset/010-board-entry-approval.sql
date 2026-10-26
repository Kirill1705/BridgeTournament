ALTER TABLE board_entries ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'APPROVED';
ALTER TABLE board_entries ADD CONSTRAINT ck_board_entry_status CHECK (status IN ('DRAFT', 'APPROVED'));
ALTER TABLE board_entries ADD COLUMN revision INTEGER NOT NULL DEFAULT 0 CHECK (revision >= 0);

DROP INDEX uq_standalone_board_entry_writer_board;
CREATE UNIQUE INDEX uq_standalone_board_entry_writer_board
    ON board_entries (board_id, writer_id)
    WHERE ns IS NULL AND ew IS NULL AND removed = FALSE;
