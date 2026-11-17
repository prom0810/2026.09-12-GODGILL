-- Run on a test DB after 01 + 03, or 09 + 10 + 11 + 12 + 13. Assumes unmodified defaults.
BEGIN;
DO $$ BEGIN
    IF (SELECT count(*) FROM route_facility_weight) <> 12 THEN
        RAISE EXCEPTION 'Expected two bands with six weights each';
    END IF;
    IF EXISTS (SELECT 1 FROM route_facility_weight WHERE weight < 0 OR weight > 0.40) THEN
        RAISE EXCEPTION 'Invalid individual support budget';
    END IF;
    IF EXISTS (SELECT 1 FROM route_facility_weight
               WHERE facility_type IN ('CCTV', 'STREET_LIGHT', 'POLICE') GROUP BY age_band
               HAVING abs(sum(weight) - CASE age_band WHEN 'UNDER_14' THEN 0.40 ELSE 0.30 END) > 1e-9) THEN
        RAISE EXCEPTION 'Effective budget must include only one help facility';
    END IF;
    IF (SELECT jsonb_object_agg(facility_type, weight) FROM route_facility_weight WHERE age_band = 'UNDER_14')
       IS NOT DISTINCT FROM
       (SELECT jsonb_object_agg(facility_type, weight) FROM route_facility_weight WHERE age_band = 'AGE_14_PLUS') THEN
        RAISE EXCEPTION 'Age preferences must differ';
    END IF;
    IF EXISTS (SELECT 1 FROM route_facility_weight WHERE
        (facility_type = 'CCTV' AND weight <> 0.04) OR
        (facility_type = 'STREET_LIGHT' AND weight <> 0.06) OR
        (age_band = 'UNDER_14' AND facility_type IN ('POLICE', 'CONVENIENCE_STORE', 'FIRE_STATION') AND weight <> 0.30) OR
        (age_band = 'AGE_14_PLUS' AND facility_type IN ('POLICE', 'CONVENIENCE_STORE', 'FIRE_STATION') AND weight <> 0.20) OR
        (facility_type = 'EMERGENCY_BELL' AND weight <> 0.0)) THEN
        RAISE EXCEPTION 'Expected identical help facility roles with stronger child access preference';
    END IF;
END $$;
ROLLBACK;
