# --- !Ups
ALTER TABLE uploads
  ADD COLUMN s3_mode text CHECK (s3_mode IN ('direct','presigned','multipart')),
  ADD COLUMN s3_upload_id text,
  ADD COLUMN s3_etag text,
  ADD COLUMN s3_bucket text,
  ADD CONSTRAINT s3_location CHECK ((s3_mode IS NULL) = (s3_bucket IS NULL)),
  ADD CONSTRAINT verified_s3 CHECK (s3_mode IS NULL OR state <> 'READY' OR s3_etag IS NOT NULL);
# --- !Downs
-- Refuse downgrade while any object could be mistaken for local chunks.
ALTER TABLE uploads ADD CONSTRAINT no_remote_uploads CHECK (s3_mode IS NULL);
ALTER TABLE uploads DROP CONSTRAINT no_remote_uploads, DROP COLUMN s3_mode,
 DROP COLUMN s3_upload_id, DROP COLUMN s3_etag, DROP COLUMN s3_bucket;
