ALTER TABLE park_project
    ADD address VARCHAR(255) NOT NULL DEFAULT '',
    ADD latitude DECIMAL(11,8) NULL,
    ADD longitude DECIMAL(11,8) NULL,
    ADD CONSTRAINT chk_park_coordinates CHECK (
      (latitude IS NULL AND longitude IS NULL) OR
      (latitude IS NOT NULL AND longitude IS NOT NULL AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180)
    );
