CREATE TABLE park_vehicle_group (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    UNIQUE KEY uq_park_vehicle_group (tenant_id,project_id,name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_vehicle (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    plate_no VARCHAR(24) NOT NULL,
    plate_color VARCHAR(20) NULL,
    vehicle_type VARCHAR(24) NOT NULL DEFAULT 'TEMPORARY',
    group_id BIGINT NULL,
    remark VARCHAR(240) NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uq_park_vehicle (tenant_id,project_id,plate_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_vehicle_auth (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    plate_no VARCHAR(24) NOT NULL,
    authorization_type VARCHAR(24) NOT NULL,
    starts_at DATETIME(3) NOT NULL,
    ends_at DATETIME(3) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    KEY idx_park_vehicle_auth (tenant_id,project_id,plate_no,starts_at,ends_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_month_card (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    plate_no VARCHAR(24) NOT NULL,
    starts_at DATETIME(3) NOT NULL,
    ends_at DATETIME(3) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    KEY idx_park_month_card (tenant_id,project_id,plate_no,starts_at,ends_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_month_card_order (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    month_card_id BIGINT NOT NULL,
    order_no VARCHAR(64) NOT NULL,
    amount_cents BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uq_park_month_order (order_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_blacklist (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    plate_no VARCHAR(24) NOT NULL,
    reason VARCHAR(150) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    UNIQUE KEY uq_park_blacklist (tenant_id,project_id,plate_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_fee_rule (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    UNIQUE KEY uq_park_fee_rule (tenant_id,project_id,name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_fee_rule_version (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    rule_id BIGINT NOT NULL,
    version_number INT NOT NULL,
    effective_at DATETIME(3) NOT NULL,
    free_seconds BIGINT UNSIGNED NOT NULL,
    deduct_free BOOLEAN NOT NULL,
    first_hour_cents BIGINT UNSIGNED NOT NULL,
    later_hour_cents BIGINT UNSIGNED NOT NULL,
    max_cents BIGINT UNSIGNED NOT NULL,
    grace_seconds BIGINT UNSIGNED NOT NULL,
    UNIQUE KEY uq_park_fee_rule_version (rule_id,version_number),
    KEY idx_park_fee_active (tenant_id,project_id,effective_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_fee_rule_period (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    rule_version_id BIGINT NOT NULL,
    start_local TIME NOT NULL,
    end_local TIME NOT NULL,
    hour_cents BIGINT NOT NULL,
    KEY idx_park_fee_period (rule_version_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_session (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    plate_no VARCHAR(24) NOT NULL,
    status VARCHAR(24) NOT NULL,
    vehicle_type VARCHAR(24) NOT NULL,
    rule_version_id BIGINT NULL,
    entry_lane_id BIGINT NOT NULL,
    entry_at DATETIME(3) NOT NULL,
    exit_lane_id BIGINT NULL,
    exit_device_id BIGINT NULL,
    exit_at DATETIME(3) NULL,
    command_id VARCHAR(64) NULL,
    last_event_id VARCHAR(100) NOT NULL,
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    active_plate VARCHAR(24) GENERATED ALWAYS AS (CASE WHEN status IN ('PENDING_ENTRY','IN_PARK','PENDING_EXIT') THEN plate_no ELSE NULL END) STORED,
    UNIQUE KEY uq_park_session_active (tenant_id,project_id,active_plate),
    KEY idx_park_session_plate (tenant_id,project_id,plate_no,entry_at),
    KEY idx_park_session_state (tenant_id,project_id,status,entry_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_pass_record (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    lane_id BIGINT NOT NULL,
    session_id BIGINT NULL,
    event_id VARCHAR(100) NOT NULL,
    event_type VARCHAR(40) NOT NULL,
    direction VARCHAR(12) NOT NULL,
    plate_no VARCHAR(24) NULL,
    vehicle_type VARCHAR(24) NULL,
    historical BOOLEAN NOT NULL,
    decision VARCHAR(40) NOT NULL,
    image_id BIGINT NULL,
    plate_image_id BIGINT NULL,
    occurred_at DATETIME(3) NOT NULL,
    UNIQUE KEY uq_park_pass_event (device_id,event_id),
    KEY idx_park_pass_plate (tenant_id,project_id,plate_no,occurred_at),
    KEY idx_park_pass_recent (tenant_id,project_id,occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_exception (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    device_id BIGINT NULL,
    lane_id BIGINT NULL,
    session_id BIGINT NULL,
    event_id VARCHAR(100) NULL,
    plate_no VARCHAR(24) NULL,
    reason VARCHAR(40) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'OPEN',
    occurred_at DATETIME(3) NOT NULL,
    KEY idx_park_exception (tenant_id,project_id,status,occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_order (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    session_id BIGINT NOT NULL,
    plate_no VARCHAR(24) NOT NULL,
    rule_version_id BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL,
    original_cents BIGINT NOT NULL,
    discount_cents BIGINT NOT NULL DEFAULT 0,
    due_cents BIGINT NOT NULL,
    paid_cents BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    calculated_at DATETIME(3) NOT NULL,
    paid_at DATETIME(3) NULL,
    UNIQUE KEY uq_park_order_session (tenant_id,project_id,session_id),
    KEY idx_park_order_plate (tenant_id,project_id,plate_no,created_at),
    KEY idx_park_order_time (tenant_id,project_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_payment (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    provider VARCHAR(24) NOT NULL,
    transaction_no VARCHAR(80) NOT NULL,
    amount_cents BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL,
    simulated BOOLEAN NOT NULL,
    operator_id BIGINT NULL,
    paid_at DATETIME(3) NOT NULL,
    UNIQUE KEY uq_park_payment_tx (tenant_id,provider,transaction_no),
    KEY idx_park_payment_order (tenant_id,project_id,order_id),
    KEY idx_park_payment_time (tenant_id,project_id,paid_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_refund (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    payment_id BIGINT NOT NULL,
    refund_no VARCHAR(80) NOT NULL,
    amount_cents BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uq_park_refund (tenant_id,refund_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_coupon (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    code VARCHAR(40) NOT NULL,
    name VARCHAR(100) NOT NULL,
    amount_cents BIGINT NULL,
    status VARCHAR(24) NOT NULL,
    UNIQUE KEY uq_park_coupon (tenant_id,project_id,code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_coupon_record (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    coupon_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    discount_cents BIGINT NOT NULL,
    used_at DATETIME(3) NOT NULL,
    UNIQUE KEY uq_park_coupon_record (coupon_id,order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_shift (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    operator_id BIGINT NOT NULL,
    status VARCHAR(24) NOT NULL,
    started_at DATETIME(3) NOT NULL,
    ended_at DATETIME(3) NULL,
    amount_cents BIGINT NOT NULL DEFAULT 0,
    KEY idx_park_shift (tenant_id,project_id,started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_reconciliation (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    business_date DATE NOT NULL,
    provider VARCHAR(24) NOT NULL,
    status VARCHAR(24) NOT NULL,
    system_cents BIGINT NOT NULL,
    provider_cents BIGINT NULL,
    UNIQUE KEY uq_park_reconcile (tenant_id,project_id,business_date,provider)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_daily_report (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    business_date DATE NOT NULL,
    entrance_count BIGINT NOT NULL,
    exit_count BIGINT NOT NULL,
    amount_cents BIGINT NOT NULL,
    UNIQUE KEY uq_park_daily (tenant_id,project_id,business_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE park_openapi_client (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    project_id BIGINT NOT NULL,
    client_code VARCHAR(64) NOT NULL,
    name VARCHAR(100) NOT NULL,
    credential_reference VARCHAR(200) NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    UNIQUE KEY uq_park_openapi (tenant_id,client_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO system_menu (id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show) VALUES
(1500040, '车辆管理', '', 1, 4, 1500000, 'vehicles', 'ep:van', '', '', 0, b'1', b'1', b'1'),
(1500041, '车辆档案', 'parking:vehicle:query', 2, 1, 1500040, 'vehicle', 'ep:collection', 'parking/vehicle/index', 'ParkingVehicle', 0, b'1', b'1', b'1'),
(1500042, '月租车辆', 'parking:vehicle:query', 2, 2, 1500040, 'monthly', 'ep:calendar', 'parking/monthly/index', 'ParkingMonthly', 0, b'1', b'1', b'1'),
(1500043, '黑名单', 'parking:vehicle:query', 2, 4, 1500040, 'blacklist', 'ep:warning', 'parking/blacklist/index', 'ParkingBlacklist', 0, b'1', b'1', b'1'),
(1500044, '免费车辆', 'parking:vehicle:query', 2, 3, 1500040, 'free', 'ep:discount', 'parking/free/index', 'ParkingFree', 0, b'1', b'1', b'1'),
(1500050, '停车管理', '', 1, 5, 1500000, 'sessions', 'ep:location', '', '', 0, b'1', b'1', b'1'),
(1500051, '在场车辆', 'parking:session:query', 2, 1, 1500050, 'in-park', 'ep:position', 'parking/inpark/index', 'ParkingInPark', 0, b'1', b'1', b'1'),
(1500052, '进出记录', 'parking:passage:query', 2, 2, 1500050, 'passage', 'ep:tickets', 'parking/passage/index', 'ParkingPassage', 0, b'1', b'1', b'1'),
(1500053, '异常记录', 'parking:exception:query', 2, 3, 1500050, 'exceptions', 'ep:warning', 'parking/exceptions/index', 'ParkingException', 0, b'1', b'1', b'1'),
(1500060, '收费管理', '', 1, 6, 1500000, 'billing', 'ep:money', '', '', 0, b'1', b'1', b'1'),
(1500061, '收费规则', 'parking:billing:query', 2, 1, 1500060, 'rules', 'ep:setting', 'parking/rules/index', 'ParkingRules', 0, b'1', b'1', b'1'),
(1500062, '计费模拟', 'parking:billing:query', 2, 2, 1500060, 'calculator', 'ep:calculator', 'parking/calculator/index', 'ParkingCalculator', 0, b'1', b'1', b'1'),
(1500063, '收费订单', 'parking:order:query', 2, 3, 1500060, 'orders', 'ep:document', 'parking/orders/index', 'ParkingOrders', 0, b'1', b'1', b'1'),
(1500070, '财务管理', '', 1, 7, 1500000, 'finance', 'ep:wallet', '', '', 0, b'1', b'1', b'1'),
(1500071, '收费流水', 'parking:payment:query', 2, 1, 1500070, 'payments', 'ep:receipt', 'parking/payments/index', 'ParkingPayments', 0, b'1', b'1', b'1'),
(1500130, '维护车辆', 'parking:vehicle:write', 3, 1, 1500041, '', '', '', '', 0, b'1', b'1', b'1'),
(1500131, '新增收费规则版本', 'parking:billing:write', 3, 1, 1500061, '', '', '', '', 0, b'1', b'1', b'1'),
(1500132, '模拟支付', 'parking:payment:mock', 3, 1, 1500063, '', '', '', '', 0, b'1', b'1', b'1');

INSERT INTO system_role_menu (role_id, menu_id, tenant_id) VALUES
(1500001,1500040,1),
(1500001,1500041,1),
(1500001,1500042,1),
(1500001,1500043,1),
(1500001,1500044,1),
(1500001,1500050,1),
(1500001,1500051,1),
(1500001,1500052,1),
(1500001,1500053,1),
(1500001,1500060,1),
(1500001,1500061,1),
(1500001,1500062,1),
(1500001,1500063,1),
(1500001,1500070,1),
(1500001,1500071,1),
(1500001,1500130,1),
(1500001,1500131,1),
(1500001,1500132,1),
(1500002,1500040,1),
(1500002,1500041,1),
(1500002,1500042,1),
(1500002,1500043,1),
(1500002,1500044,1),
(1500002,1500050,1),
(1500002,1500051,1),
(1500002,1500052,1),
(1500002,1500053,1),
(1500002,1500060,1),
(1500002,1500061,1),
(1500002,1500062,1),
(1500002,1500063,1),
(1500002,1500070,1),
(1500002,1500071,1),
(1500002,1500130,1),
(1500002,1500131,1),
(1500002,1500132,1),
(1500003,1500050,1),
(1500003,1500051,1),
(1500003,1500052,1),
(1500003,1500053,1),
(1500003,1500060,1),
(1500003,1500063,1),
(1500003,1500132,1),
(1500004,1500060,1),
(1500004,1500061,1),
(1500004,1500062,1),
(1500004,1500063,1),
(1500004,1500070,1),
(1500004,1500071,1),
(1500005,1500050,1),
(1500005,1500052,1),
(1500005,1500053,1),
(1500006,1500050,1),
(1500006,1500051,1),
(1500006,1500052,1),
(1500006,1500053,1),
(1500006,1500060,1),
(1500006,1500063,1),
(1500007,1500040,1),
(1500007,1500041,1),
(1500007,1500042,1),
(1500007,1500043,1),
(1500007,1500044,1),
(1500007,1500050,1),
(1500007,1500051,1),
(1500007,1500052,1),
(1500007,1500053,1),
(1500007,1500060,1),
(1500007,1500063,1);
