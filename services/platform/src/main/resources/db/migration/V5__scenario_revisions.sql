ALTER TABLE scenario_version ADD COLUMN parent_id uuid REFERENCES scenario_version(id);
ALTER TABLE scenario_version ADD COLUMN root_id uuid;
ALTER TABLE scenario_version ADD COLUMN superseded_by uuid REFERENCES scenario_version(id);
UPDATE scenario_version SET root_id=id;
ALTER TABLE scenario_version ALTER COLUMN root_id SET NOT NULL;
CREATE UNIQUE INDEX scenario_lineage_version ON scenario_version(root_id,version);
