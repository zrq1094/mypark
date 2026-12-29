-- Preserve the existing tenant ID, accounts, permissions and project associations.
UPDATE system_tenant SET name='展跃智能'
WHERE id=1 AND name='盟融商服' AND deleted=0;
