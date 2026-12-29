ALTER TABLE park_project ADD inner_rule_id BIGINT NULL, ADD inner_collect_here TINYINT NOT NULL DEFAULT 0;
ALTER TABLE park_pass_record ADD inner_area_id BIGINT NULL, ADD inner_entry_at DATETIME(3) NULL;
CREATE TABLE park_inner_stay (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL, project_id BIGINT NOT NULL, session_id BIGINT NOT NULL,
    area_id BIGINT NOT NULL, rule_version_id BIGINT NULL, collect_here TINYINT NOT NULL,
    prior_credit BIGINT NOT NULL DEFAULT 0, settled_cents BIGINT NOT NULL DEFAULT 0,
    duration_seconds BIGINT NULL,
    entry_at DATETIME(3) NULL, exit_at DATETIME(3) NULL,
    entry_pass_id BIGINT NOT NULL, exit_pass_id BIGINT NULL,
    pending_command VARCHAR(64) NULL, pending_until DATETIME(3) NULL,
    UNIQUE KEY uk_inner_command (tenant_id, project_id, pending_command),
    KEY ix_inner_session (tenant_id, project_id, session_id, id)
);
