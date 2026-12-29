-- pgAdmin, database equio on localhost. Stop the backend before loading.
-- Fill in account_id and account_email for a NEW disposable account (recommended),
-- OR for user 6 ONLY after running D005_limpiar_cuenta_prueba.sql. Accounts 2 and 4 are blocked.
-- Run the entire block, not a selected fragment.
DO $d005$
DECLARE
    account_id bigint := NULL;
    account_email text := NULL;
    cutoff date;
    missing_categories text;
    loaded_count integer;
    required_categories text[] := ARRAY[
        'Comida', 'Mercado', 'Transporte', 'Educación', 'Servicios', 'Ocio', 'Salud'
    ];
BEGIN
    IF current_database() <> 'equio' OR
       (inet_server_addr() IS NOT NULL AND inet_server_addr() NOT IN ('127.0.0.1'::inet, '::1'::inet)) THEN
        RAISE EXCEPTION 'Solo se permite la base equio en localhost';
    END IF;
    IF account_id IS NULL OR account_id <= 0 OR account_id IN (2, 4)
       OR account_email IS NULL OR NOT EXISTS (
           SELECT 1 FROM public.users u WHERE u.id = account_id
           AND lower(u.email) = lower(trim(account_email))
       ) THEN
        RAISE EXCEPTION 'Indica el ID y el correo de una cuenta desechable valida (no 2 ni 4)';
    END IF;

    PERFORM set_config('app.current_user_id', account_id::text, true);
    PERFORM pg_advisory_xact_lock(761230, 2005);

    IF EXISTS (SELECT 1 FROM public.movements m WHERE m.user_id = account_id) THEN
        RAISE EXCEPTION 'La cuenta ya tiene movimientos. Usa una cuenta nueva o ejecuta D005_limpiar_cuenta_prueba.sql';
    END IF;
    IF EXISTS (SELECT 1 FROM public.radar_pattern_states s WHERE s.user_id = account_id)
       OR EXISTS (SELECT 1 FROM public.radar_pattern_exclusions e WHERE e.user_id = account_id)
       OR EXISTS (SELECT 1 FROM public.radar_notifications n WHERE n.user_id = account_id)
       OR EXISTS (SELECT 1 FROM public.radar_semantic_decisions d WHERE d.user_id = account_id) THEN
        RAISE EXCEPTION 'La cuenta conserva estado previo del Radar. Limpiala antes de cargar D005';
    END IF;

    SELECT (now() AT TIME ZONE r.timezone)::date INTO cutoff
    FROM public.radar_preferences r JOIN public.profiles p USING (user_id)
    WHERE r.user_id = account_id AND p.currency = 'PEN'
      AND r.max_amount_currency = 'PEN' AND r.max_amount = 15
      AND r.frequency <> 'DISABLED';
    IF cutoff IS NULL THEN
        RAISE EXCEPTION 'Activa Radar, usa PEN y fija el limite en S/ 15,00 antes de cargar D005';
    END IF;

    SELECT string_agg(req.name, ', ') INTO missing_categories
    FROM unnest(required_categories) AS req(name)
    WHERE (SELECT count(*) FROM public.categories c
           WHERE c.user_id = account_id AND lower(trim(c.name)) = lower(req.name)) <> 1;
    IF missing_categories IS NOT NULL THEN
        RAISE EXCEPTION 'Faltan o estan duplicadas: %', missing_categories;
    END IF;

    -- D005 blind holdout (unseen notes vs D003/D004): 8 local positives, 10 semantic positives,
    -- 1 CATEGORY-only fallback group, hard negatives, 3 ambiguous pairs, burst, boundary, and INCOME controls.
    WITH series(kind, category, note, amount, at_time, days_ago) AS (
        VALUES
          -- [LOCAL 1-3] Omitted connector (A B <-> A de/con B)
          ('EXPENSE', 'Comida', 'pan chicharrón', 12.00, '08:25', ARRAY[2,9,17,25,36,48,65,80]),
          ('EXPENSE', 'Comida', 'pan con chicharrón', 12.50, '08:40', ARRAY[5,14,22,30,42,57,72,86]),
          ('EXPENSE', 'Comida', 'arroz leche', 5.00, '17:10', ARRAY[3,11,19,27,38,52,67,82]),
          ('EXPENSE', 'Comida', 'arroz con leche', 5.50, '17:25', ARRAY[7,15,24,44,59,74,88]),
          ('EXPENSE', 'Comida', 'mate manzanilla', 4.00, '16:05', ARRAY[1,8,16,23,29,40,54,69,84]),
          ('EXPENSE', 'Comida', 'mate de manzanilla', 4.00, '16:20', ARRAY[4,13,21,34,49,64,79]),

          -- [LOCAL 4-6] Exact regular singular / plural (1 word, len >= 4)
          ('EXPENSE', 'Comida', 'empanada', 6.00, '10:25', ARRAY[2,10,18,26,35,47,63,78]),
          ('EXPENSE', 'Comida', 'empanadas', 6.50, '10:40', ARRAY[6,14,22,29,41,56,71,85]),
          ('EXPENSE', 'Comida', 'galleta', 2.50, '16:15', ARRAY[1,7,13,20,27,37,51,66,81]),
          ('EXPENSE', 'Comida', 'galletas', 3.00, '16:30', ARRAY[4,12,19,25,33,48,62,77]),
          ('EXPENSE', 'Comida', 'humita', 5.00, '17:35', ARRAY[3,12,21,28,39,53,68,83]),
          ('EXPENSE', 'Comida', 'humitas', 5.00, '17:50', ARRAY[8,16,24,45,60,75,89]),

          -- [LOCAL 7-8] Exact fare prefix within same explicit category
          ('EXPENSE', 'Transporte', 'colectivo', 5.00, '07:40', ARRAY[1,5,11,17,23,29,34,46,61,76]),
          ('EXPENSE', 'Transporte', 'pasaje colectivo', 5.00, '07:55', ARRAY[3,9,15,21,27,40,55,70,84]),
          ('EXPENSE', 'Transporte', 'cúster', 2.00, '18:15', ARRAY[2,6,12,18,24,30,36,50,65,79]),
          ('EXPENSE', 'Transporte', 'pasaje cúster', 2.00, '18:30', ARRAY[4,10,16,22,28,43,58,73,87]),

          -- [SEMANTIC 9-18] Model evaluation (Peruvian/LATAM synonyms, spelling, subtypes, English)
          ('EXPENSE', 'Transporte', 'cochera', 8.00, '19:00', ARRAY[2,9,16,23,30,39,53,68,82]),
          ('EXPENSE', 'Transporte', 'estacionamiento', 8.00, '19:15', ARRAY[6,13,20,27,45,59,74,88]),
          ('EXPENSE', 'Comida', 'espresso', 7.00, '08:50', ARRAY[1,8,15,22,29,37,51,66,80]),
          ('EXPENSE', 'Comida', 'espreso', 7.00, '09:05', ARRAY[5,12,19,26,43,57,72,86]),
          ('EXPENSE', 'Comida', 'torta chocolate', 10.00, '16:40', ARRAY[3,11,19,27,38,52,67,81]),
          ('EXPENSE', 'Comida', 'pastel chocolate', 10.00, '16:55', ARRAY[7,15,23,44,58,73,87]),
          ('EXPENSE', 'Ocio', 'cerveza', 10.00, '21:10', ARRAY[4,11,18,25,35,49,64,78]),
          ('EXPENSE', 'Ocio', 'chela', 10.00, '21:25', ARRAY[7,14,21,28,42,56,71,85]),
          ('EXPENSE', 'Comida', 'gaseosa', 3.50, '15:05', ARRAY[2,8,14,20,26,34,48,63,77]),
          ('EXPENSE', 'Comida', 'gaseosa helada', 3.50, '15:20', ARRAY[5,11,17,23,29,40,54,69,83]),
          ('EXPENSE', 'Comida', 'yogurt', 4.50, '10:10', ARRAY[1,9,17,25,36,50,65,79]),
          ('EXPENSE', 'Comida', 'yogurt fresa', 4.50, '10:25', ARRAY[4,12,20,28,41,55,70,84]),
          ('EXPENSE', 'Comida', 'quinua', 3.50, '07:15', ARRAY[3,10,17,24,33,47,62,76]),
          ('EXPENSE', 'Comida', 'vaso quinua', 3.50, '07:30', ARRAY[6,13,20,27,39,53,68,82]),
          ('EXPENSE', 'Transporte', 'peaje', 7.50, '08:10', ARRAY[5,12,19,26,38,52,67,81]),
          ('EXPENSE', 'Transporte', 'peaje autopista', 7.50, '08:25', ARRAY[8,15,22,44,58,73,87]),
          ('EXPENSE', 'Comida', 'bagel', 8.00, '09:30', ARRAY[2,10,18,26,37,51,66,80]),
          ('EXPENSE', 'Comida', 'sesame bagel', 8.00, '09:45', ARRAY[6,14,22,43,57,72,86]),
          ('EXPENSE', 'Servicios', 'encomienda', 12.00, '14:25', ARRAY[4,13,22,30,41,56,71,85]),
          ('EXPENSE', 'Servicios', 'envío paquete', 12.00, '14:40', ARRAY[9,18,27,48,63,78,90]),

          -- [CATEGORY FALLBACK] Blank / payment-only / vague notes WITH explicit category (Ocio)
          -- Intentionally has 5 dates in block0 (0 prior continuity blocks) so it tests CATEGORY without eclipsing top 3 NOTE.
          ('EXPENSE', 'Ocio', NULL, 5.00, '20:00', ARRAY[4,16]),
          ('EXPENSE', 'Ocio', 'yape', 5.00, '20:10', ARRAY[10]),
          ('EXPENSE', 'Ocio', 'plin', 5.00, '20:15', ARRAY[22]),
          ('EXPENSE', 'Ocio', 'cositas', 5.00, '20:20', ARRAY[28]),
          ('EXPENSE', 'Ocio', NULL, 5.00, '20:05', ARRAY[40,55]),

          -- [HARD NEGATIVES] Must stay strictly separate
          ('EXPENSE', 'Comida', 'pan queso', 6.00, '08:30', ARRAY[3,18,45]),
          ('EXPENSE', 'Comida', 'pan con queso', 6.00, '08:35', ARRAY[10,24,52]),
          ('EXPENSE', 'Comida', 'pan de queso', 6.00, '08:40', ARRAY[15,28,60]),
          ('EXPENSE', 'Mercado', 'arroz bolsa 5kg', 22.00, '18:00', ARRAY[6,36,66]),
          ('EXPENSE', 'Mercado', 'gaseosa 3L', 11.00, '18:45', ARRAY[7,19,29,46,72]),
          ('EXPENSE', 'Comida', 'chocolate', 4.00, '16:50', ARRAY[5,16,26,42,68]),
          ('EXPENSE', 'Comida', 'salchipapa', 14.00, '20:30', ARRAY[8,21,49,77]),
          ('EXPENSE', 'Transporte', 'pasaje', 2.50, '07:50', ARRAY[11,23,51,79]),
          ('EXPENSE', 'Mercado', 'metro', 14.00, '18:35', ARRAY[9,18,27,44,70]),
          ('EXPENSE', 'Transporte', 'pasaje metro', 3.20, '18:25', ARRAY[10,20,30,47,73]),
          ('EXPENSE', 'Mercado', 'papa', 5.00, '11:15', ARRAY[6,15,25,40,66]),
          ('EXPENSE', NULL, 'papá', 15.00, '11:20', ARRAY[7,17,27,43,69]),
          ('EXPENSE', 'Mercado', 'Oxxo', 7.00, '19:20', ARRAY[3,11,19,27,45,71]),
          ('EXPENSE', 'Mercado', 'oxxo', 7.00, '19:25', ARRAY[7,15,23,49,75]),
          ('EXPENSE', 'Transporte', 'Uber', 14.00, '22:00', ARRAY[4,14,24,42,70]),
          ('EXPENSE', 'Comida', 'Uber Eats', 14.00, '21:55', ARRAY[5,15,25,44,72]),
          ('EXPENSE', 'Educación', 'anillado', 6.00, '13:30', ARRAY[9,21,48,76]),
          ('EXPENSE', 'Educación', 'fólder', 3.50, '13:40', ARRAY[12,24,52,80]),
          ('EXPENSE', 'Salud', 'ibuprofeno', 5.00, '12:15', ARRAY[8,19,46,74]),

          -- [AMBIGUOUS] Umbrella term vs specific item (for abstention tracking)
          ('EXPENSE', 'Comida', 'snack', 4.00, '16:25', ARRAY[6,15,24,41,69]),
          ('EXPENSE', 'Comida', 'bebida', 4.00, '15:15', ARRAY[8,17,26,44,71]),
          ('EXPENSE', 'Comida', 'lomo saltado', 14.00, '13:15', ARRAY[5,14,23,40,67]),
          ('EXPENSE', 'Comida', 'almuerzo', 14.00, '13:10', ARRAY[9,18,27,45,73]),

          -- [BURST] 6 purchases in 2 consecutive days (must NOT alert)
          ('EXPENSE', 'Comida', 'picarones', 6.00, '19:30', ARRAY[11,11,11,12,12,12]),

          -- [BOUNDARY] 4 purchases at S/ 15.00 (subtotal S/ 60.00) + 1 at S/ 15.01 (total S/ 75.01) in block0
          ('EXPENSE', 'Comida', 'ceviche', 15.00, '13:20', ARRAY[3,10,17,24,38,64]),
          ('EXPENSE', 'Comida', 'ceviche', 15.01, '13:25', ARRAY[14]),

          -- [UNCATEGORIZED NOISE] No category & no useful note (must stay ungrouped)
          ('EXPENSE', NULL, 'yape', 6.00, '20:40', ARRAY[2,11,20,29,47,73]),
          ('EXPENSE', NULL, 'pago qr', 7.00, '20:45', ARRAY[5,14,23,42,68]),
          ('EXPENSE', NULL, NULL, 9.00, '20:50', ARRAY[9,21,50]),

          -- [FIXED / INCOME CONTROLS]
          ('EXPENSE', 'Servicios', 'luz', 68.00, '19:40', ARRAY[10,40,70]),
          ('EXPENSE', NULL, 'alquiler', 950.00, '09:00', ARRAY[1,31,61]),
          ('INCOME', NULL, 'sueldo', 2600.00, '09:30', ARRAY[2,32,62]),
          ('INCOME', NULL, 'reembolso', 20.00, '17:00', ARRAY[12]),
          ('INCOME', NULL, 'colectivo', 5.00, '08:00', ARRAY[7]),
          ('INCOME', NULL, 'empanada', 6.00, '11:00', ARRAY[13]),
          ('INCOME', NULL, 'cerveza', 10.00, '21:30', ARRAY[16])
    )
    INSERT INTO public.movements(user_id, date, type, amount, category_id, description, created_at, updated_at)
    SELECT account_id, (cutoff - ages.age) + s.at_time::time,
           s.kind,
           s.amount, c.id, s.note, localtimestamp, localtimestamp
    FROM series s
    CROSS JOIN LATERAL unnest(s.days_ago) AS ages(age)
    LEFT JOIN public.categories c ON c.user_id = account_id
        AND lower(trim(c.name)) = lower(s.category);

    GET DIAGNOSTICS loaded_count = ROW_COUNT;
    IF loaded_count <> 443 THEN
        RAISE EXCEPTION 'Se esperaban 443 filas, se prepararon %. Carga revertida', loaded_count;
    END IF;
    RAISE NOTICE 'D005: % movimientos; ventana % / %; usuario %',
        loaded_count, cutoff - 30, cutoff - 1, account_id;
END;
$d005$;
