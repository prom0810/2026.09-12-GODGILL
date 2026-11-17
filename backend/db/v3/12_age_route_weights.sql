-- Apply after 11. Explicit age preferences; experimental service policy, not measured safety effects.
-- Both bands retain the same 0.10 facility budget. Previous values are backed up once.
-- Historical V4 policy. Apply 13_facility_image_policy.sql for the current unified facility policy.
BEGIN;
LOCK TABLE route_facility_weight IN SHARE ROW EXCLUSIVE MODE;

DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM route_weight_policy_history WHERE policy_id = 'AGE_PREFERENCES_V4') THEN
        INSERT INTO route_weight_policy_history (policy_id, previous_weights)
        SELECT 'AGE_PREFERENCES_V4', COALESCE(jsonb_agg(to_jsonb(w) ORDER BY age_band, facility_type), '[]'::jsonb)
        FROM route_facility_weight w;

        INSERT INTO route_facility_weight (age_band, facility_type, weight) VALUES
            ('UNDER_14', 'CCTV', 0.02), ('UNDER_14', 'STREET_LIGHT', 0.03),
            ('UNDER_14', 'POLICE', 0.05), ('UNDER_14', 'EMERGENCY_BELL', 0.0),
            ('UNDER_14', 'CONVENIENCE_STORE', 0.0), ('UNDER_14', 'FIRE_STATION', 0.0),
            ('AGE_14_PLUS', 'CCTV', 0.02), ('AGE_14_PLUS', 'STREET_LIGHT', 0.05),
            ('AGE_14_PLUS', 'POLICE', 0.03), ('AGE_14_PLUS', 'EMERGENCY_BELL', 0.0),
            ('AGE_14_PLUS', 'CONVENIENCE_STORE', 0.0), ('AGE_14_PLUS', 'FIRE_STATION', 0.0)
        ON CONFLICT (age_band, facility_type) DO UPDATE SET weight = EXCLUDED.weight;
    END IF;
END $$;
COMMENT ON TABLE route_facility_weight IS '연령별 시설 선호 정책. 연령별 합계 0.10 이하. 실측 안전 확률이 아님';
COMMIT;
