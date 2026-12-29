CREATE TABLE park_vehicle_type_fee (
 tenant_id BIGINT NOT NULL,
 project_id BIGINT NOT NULL,
 vehicle_type_id BIGINT NOT NULL,
 rule_id BIGINT NOT NULL,
 PRIMARY KEY (tenant_id, project_id, vehicle_type_id),
 KEY idx_type_fee (tenant_id, vehicle_type_id)
);
