-- Units released into a machine slot before this fix kept lab_id = NULL and the storeroom location
-- (QA 1, TC-06 and TC-09: TNR-WIL-2026-002, FIL-WIL-2026-015, DRM-WIL-2026-005 in the dev database).
-- UnitStatusServiceImpl.transitionIntoSlot now copies the machine's lab and location on release;
-- this brings the existing rows in line. Only IN_USE units in a slot are touched, and only when they
-- differ from their machine, so the statement changes nothing on a clean database.
UPDATE units u
   SET lab_id     = m.lab_id,
       location   = m.location,
       updated_at = now(),
       version    = u.version + 1
  FROM machine_slots s
  JOIN units m ON m.asset_id = s.machine_id
 WHERE u.slot_id = s.slot_id
   AND u.inventory_status = 'IN_USE'
   AND (u.lab_id IS DISTINCT FROM m.lab_id OR u.location IS DISTINCT FROM m.location);
