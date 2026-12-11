ALTER TABLE movements
    ADD COLUMN author_id UUID REFERENCES users(id),
    ADD COLUMN author_label VARCHAR(120),
    ADD COLUMN description VARCHAR(100);
