-- M3: summary of the code graph (counts, resolution statistics, diagnostics sample) per snapshot.
-- The graph itself is persisted from M4 (code_nodes / code_edges).
ALTER TABLE analysis_snapshots ADD COLUMN code_summary jsonb;
