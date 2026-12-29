-- Include coupon permissions in the parking package ceiling. Existing roles are not elevated.
UPDATE system_tenant_package
SET menu_ids=JSON_MERGE_PRESERVE(menu_ids,JSON_ARRAY(1500300,1500301,1500302,1500303))
WHERE id=1500001 AND deleted=0 AND JSON_CONTAINS(menu_ids,'1500000')
 AND NOT JSON_CONTAINS(menu_ids,'1500300');
