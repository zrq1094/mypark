ALTER TABLE park_camera_led
  ADD COLUMN vacancy_enabled BOOLEAN NOT NULL DEFAULT FALSE,
  ADD COLUMN vacancy_requested_at DATETIME(3) NULL;
