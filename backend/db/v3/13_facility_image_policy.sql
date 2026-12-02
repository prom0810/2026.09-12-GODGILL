-- After 12: equal treatment of police, convenience stores and fire stations.
-- Their weights are alternatives, not additive: only the closest help facility contributes.
-- Effective budgets: UNDER_14 = 0.04 + 0.06 + 0.30 = 0.40, AGE_14_PLUS = 0.30.
-- The app separately consumes the existing /api/road-images imageRisk data. No new image schema.
-- Historical V5 policy. Apply 14_help_facility_priority.sql for the stronger facility preference.
BEGIN;
LOCK TABLE route_facility_weight IN SHARE ROW EXCLUSIVE MODE;

DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM route_weight_policy_history WHERE policy_id = 'FACILITY_IMAGE_V5') THEN
        INSERT INTO route_weight_policy_history (policy_id, previous_weights)
        SELECT 'FACILITY_IMAGE_V5', COALESCE(jsonb_agg(to_jsonb(w) ORDER BY age_band, facility_type), '[]'::jsonb)
        FROM route_facility_weight w;

        INSERT INTO route_facility_weight (age_band, facility_type, weight) VALUES
            ('UNDER_14', 'CCTV', 0.04), ('UNDER_14', 'STREET_LIGHT', 0.06),
            ('UNDER_14', 'POLICE', 0.30), ('UNDER_14', 'CONVENIENCE_STORE', 0.30),
            ('UNDER_14', 'FIRE_STATION', 0.30), ('UNDER_14', 'EMERGENCY_BELL', 0.0),
            ('AGE_14_PLUS', 'CCTV', 0.04), ('AGE_14_PLUS', 'STREET_LIGHT', 0.06),
            ('AGE_14_PLUS', 'POLICE', 0.20), ('AGE_14_PLUS', 'CONVENIENCE_STORE', 0.20),
            ('AGE_14_PLUS', 'FIRE_STATION', 0.20), ('AGE_14_PLUS', 'EMERGENCY_BELL', 0.0)
        ON CONFLICT (age_band, facility_type) DO UPDATE SET weight = EXCLUDED.weight;
    END IF;
END $$;
COMMENT ON TABLE route_facility_weight IS '시설 접근성 중심 정책. 경찰·편의점·소방서는 동일 가중치, 가장 가까운 한 곳만 반영. CCTV+조명+도움 시설 합계 0.40 이하';
COMMIT;
