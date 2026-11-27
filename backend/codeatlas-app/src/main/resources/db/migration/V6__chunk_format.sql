-- M8: chunks carry the format they were built with; older formats are rebuilt on next use (decision #55).
ALTER TABLE chunk_index ADD COLUMN chunk_format int NOT NULL DEFAULT 1;
