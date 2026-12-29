ALTER TABLE park_project ADD overflow_mode VARCHAR(8) NOT NULL DEFAULT 'TEMP';
ALTER TABLE park_session ADD smart_card_id BIGINT NULL, ADD promoted_at DATETIME(3) NULL,
    ADD INDEX ix_smart_queue (tenant_id,project_id,smart_card_id,promoted_at,status);
