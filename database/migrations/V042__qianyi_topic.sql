CREATE TABLE park_qy_topic (
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    serial VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    product_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (tenant_id,project_id,device_id,serial)
);
