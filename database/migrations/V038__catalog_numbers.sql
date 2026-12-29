-- Keep existing valid numbers and allocate unused numbers across all tenants.
CREATE TEMPORARY TABLE mr_project_numbers (id BIGINT PRIMARY KEY, code VARCHAR(4) NOT NULL UNIQUE);
INSERT INTO mr_project_numbers (id,code)
WITH RECURSIVE digit(n) AS (SELECT 0 UNION ALL SELECT n+1 FROM digit WHERE n<9),
numbers AS (SELECT CAST(1000+a.n+10*b.n+100*c.n+1000*d.n AS CHAR) AS num
 FROM digit a CROSS JOIN digit b CROSS JOIN digit c CROSS JOIN digit d WHERE d.n<9),
available AS (SELECT num, ROW_NUMBER() OVER (ORDER BY RAND()) AS rn FROM numbers
 WHERE NOT EXISTS (SELECT 1 FROM park_project p WHERE p.deleted=0 AND p.code=num)),
ranked AS (SELECT id,code,ROW_NUMBER() OVER (PARTITION BY code ORDER BY id) AS copy_no
 FROM park_project WHERE deleted=0),
pending AS (SELECT id,ROW_NUMBER() OVER (ORDER BY id) AS rn FROM ranked
 WHERE code NOT REGEXP '^[1-9][0-9]{3}$' OR copy_no>1)
SELECT pending.id,available.num FROM pending LEFT JOIN available USING(rn);
UPDATE park_project p JOIN mr_project_numbers n ON p.id=n.id SET p.code=n.code;
DROP TEMPORARY TABLE mr_project_numbers;
ALTER TABLE park_project DROP INDEX uq_park_project_code,
 ADD UNIQUE KEY uq_park_project_code(code,active_key);

-- Prefer the lane's ID. If already occupied, use a free numeric fallback.
CREATE TEMPORARY TABLE mr_lane_numbers (id BIGINT PRIMARY KEY, code VARCHAR(64) NOT NULL);
INSERT INTO mr_lane_numbers (id,code)
WITH active AS (SELECT id,code FROM park_lane WHERE deleted=0),
candidates AS (SELECT CAST(id AS CHAR) AS num FROM active UNION ALL
 SELECT CONCAT('0',id) FROM active),
available AS (SELECT num,ROW_NUMBER() OVER (ORDER BY num) AS rn FROM candidates c
 WHERE NOT EXISTS (SELECT 1 FROM active WHERE code=c.num)
 AND NOT EXISTS (SELECT 1 FROM active WHERE CAST(id AS CHAR)=c.num AND code NOT REGEXP '^[0-9]+$')),
pending AS (SELECT l.id,ROW_NUMBER() OVER (ORDER BY l.id) AS rn FROM active l
 WHERE l.code NOT REGEXP '^[0-9]+$' AND EXISTS (SELECT 1 FROM active WHERE code=CAST(l.id AS CHAR)))
SELECT id,num FROM pending JOIN available USING(rn);
UPDATE park_lane l LEFT JOIN mr_lane_numbers n ON l.id=n.id
 SET l.code=COALESCE(n.code,CAST(l.id AS CHAR))
 WHERE l.deleted=0 AND l.code NOT REGEXP '^[0-9]+$';
DROP TEMPORARY TABLE mr_lane_numbers;
