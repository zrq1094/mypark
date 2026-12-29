ALTER TABLE park_month_card
 ADD revision INT NOT NULL DEFAULT 0,
 ADD renewal_start DATETIME(3) NULL;

CREATE TABLE park_month_renewal (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL, project_id BIGINT NOT NULL, card_id BIGINT NOT NULL,
 card_revision INT NOT NULL, plate_no VARCHAR(510) NOT NULL,
 vehicle_type_id BIGINT NOT NULL, space_count INT NOT NULL,
 previous_start DATETIME(3) NOT NULL, previous_end DATETIME(3) NOT NULL,
 previous_months SMALLINT NULL, previous_due BIGINT NOT NULL, previous_paid BIGINT NOT NULL,
 starts_at DATETIME(3) NOT NULL, ends_at DATETIME(3) NOT NULL, package_months SMALLINT NOT NULL,
 unit_cents BIGINT NOT NULL, due_cents BIGINT NOT NULL, paid_cents BIGINT NOT NULL,
 operator_id BIGINT NOT NULL, created_at DATETIME(3) NOT NULL,
 UNIQUE KEY uq_month_renewal(tenant_id,project_id,card_id,card_revision)
);
