-- Custom renewals record a total only. Existing unit prices remain unchanged.
ALTER TABLE park_month_renewal MODIFY unit_cents BIGINT NULL;
