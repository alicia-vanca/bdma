-- DCAM-284: Operator identity columns and the media owner token column (XCFG-CTR-001 §2.1).
-- V7_1 is intentionally unused (DCAM-281 needs no migration); never add it later, Flyway runs in order only.
-- V7_2_1 (Java) fills owner_token for existing files and indexes it. This part stays SQL because the
-- database backup name hashes the SQL migrations only (DatabaseRecoveryService).

-- Both stay NULL for Admin, DEV and existing BDMA accounts; they are written only when BDMA receives an
-- Operator profile from a camera (DCAM-285). SQLite cannot ADD COLUMN ... UNIQUE, and a unique index still
-- allows many NULLs. No IF NOT EXISTS: a database whose schema differs must stop here.
ALTER TABLE user ADD COLUMN operator_id TEXT;
ALTER TABLE user ADD COLUMN file_user_id TEXT;
CREATE UNIQUE INDEX ux_user_operator_id ON user (operator_id);
CREATE UNIQUE INDEX ux_user_file_user_id ON user (file_user_id);

-- Labels files and lets an owner be assigned later (DCAM-290). user_id is not touched.
ALTER TABLE files ADD COLUMN owner_token TEXT;
