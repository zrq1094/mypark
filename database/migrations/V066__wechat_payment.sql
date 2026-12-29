CREATE TABLE park_wx_trade (
  trade_no CHAR(32) NOT NULL PRIMARY KEY,
  tenant_id BIGINT NOT NULL, project_id BIGINT NOT NULL, lane_id BIGINT NOT NULL,
  order_id BIGINT NOT NULL, session_id BIGINT NOT NULL, event_id VARCHAR(100) NOT NULL,
  amount_cents BIGINT NOT NULL, payer_hash CHAR(64) NOT NULL,
  status VARCHAR(16) NOT NULL, transaction_no VARCHAR(80) NULL,
  expires_at DATETIME(3) NOT NULL, created_at DATETIME(3) NOT NULL,
  UNIQUE KEY uq_wx_transaction(transaction_no),
  KEY idx_wx_order(tenant_id,project_id,order_id,status,expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
