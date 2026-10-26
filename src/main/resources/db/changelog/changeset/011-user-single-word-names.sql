-- Existing profiles must be corrected before this migration is applied.
ALTER TABLE users ALTER COLUMN name SET NOT NULL;
ALTER TABLE users ALTER COLUMN surname SET NOT NULL;

-- One token containing a letter; hyphenated names remain valid.
-- Include Unicode spaces (in particular non-breaking spaces) and control separators.
ALTER TABLE users ADD CONSTRAINT ck_users_name_single_word CHECK (
    name ~ '[[:alpha:]]'
    AND name !~ U&'[[:space:]\001C-\001F\0085\00A0\1680\2000-\200A\2028\2029\202F\205F\3000]'
);
ALTER TABLE users ADD CONSTRAINT ck_users_surname_single_word CHECK (
    surname ~ '[[:alpha:]]'
    AND surname !~ U&'[[:space:]\001C-\001F\0085\00A0\1680\2000-\200A\2028\2029\202F\205F\3000]'
);
