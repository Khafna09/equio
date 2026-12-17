-- pgAdmin, database equio on localhost. Stop the backend before loading.
-- Fill in both fields. Run the entire block, not a selected fragment.
DO $d003$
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
        RAISE EXCEPTION 'Indica el ID y el correo de la cuenta nueva desechable, no 2 ni 4';
    END IF;
    PERFORM set_config('app.current_user_id', account_id::text, true);
    PERFORM pg_advisory_xact_lock(761230, 2003);
    IF EXISTS (SELECT 1 FROM public.movements m WHERE m.user_id = account_id) THEN
        RAISE EXCEPTION 'La cuenta ya tiene movimientos. No se inserto nada';
    END IF;

    SELECT (now() AT TIME ZONE r.timezone)::date INTO cutoff
    FROM public.radar_preferences r JOIN public.profiles p USING (user_id)
    WHERE r.user_id = account_id AND p.currency = 'PEN'
      AND r.max_amount_currency = 'PEN' AND r.max_amount = 15
      AND r.frequency <> 'DISABLED';
    IF cutoff IS NULL THEN
        RAISE EXCEPTION 'Activa Radar, usa PEN y fija el limite en S/ 15,00 antes de cargar D003';
    END IF;

    SELECT string_agg(req.name, ', ') INTO missing_categories
    FROM unnest(required_categories) AS req(name)
    WHERE (SELECT count(*) FROM public.categories c
           WHERE c.user_id = account_id AND lower(trim(c.name)) = lower(req.name)) <> 1;
    IF missing_categories IS NOT NULL THEN
        RAISE EXCEPTION 'Faltan o estan duplicadas: %', missing_categories;
    END IF;

    -- The habit labels are ground truth for D003 only. They are not sent to Radar.
    WITH series(habit, category, note, amount, at_time, days_ago) AS (
        VALUES
          ('cafe', 'Comida', 'cafe', 6, '08:40', ARRAY[2,6,11,16,23,28,36,44,52,63,76,85]),
          ('cafe', 'Comida', 'café', 6.5, '08:35', ARRAY[4,15,25,39,55,67,81]),
          ('cafe', 'Comida', 'americano', 7, '09:20', ARRAY[8,19,27,48,72,88]),
          ('molido', 'Mercado', 'cafe molido 250g', 14, '18:12', ARRAY[5,19,41,68]),
          ('molido', 'Mercado', 'café molido', 14, '17:48', ARRAY[13,27,53,84]),
          ('menu', 'Comida', 'menu', 13, '13:10', ARRAY[2,7,12,20,26,39,48,58,68,80,89]),
          ('menu', 'Comida', 'menú', 14, '12:45', ARRAY[4,14,22,29,34,46,64,77]),
          ('menu', 'Comida', 'almuerzo', 12, '13:30', ARRAY[9,17,24,41,57,71,86]),
          ('menu', 'Comida', 'menu', 16, '13:00', ARRAY[15,37,62]),
          ('combi', 'Transporte', 'combi', 2.5, '07:25', ARRAY[1,3,6,8,13,16,20,24,27,33,40,47,49,55,64,69,76,84]),
          ('combi', 'Transporte', 'pasaje combi', 2.5, '07:32', ARRAY[5,11,18,22,29,36,44,52,58,62,74,80,87]),
          ('metro', 'Transporte', 'metropolitano', 3.2, '18:35', ARRAY[3,8,13,17,21,26,33,47,56,70,82]),
          ('metro', 'Transporte', 'pasaje metro', 3.2, '18:30', ARRAY[6,15,24,44,51,75,89]),
          ('tarjeta', 'Transporte', 'recarga metro', 10, '18:00', ARRAY[2,16,30,45,69]),
          ('emoliente', 'Comida', 'emoliente', 4, '07:48', ARRAY[3,8,12,18,25,29,37,43,56,66,79,90]),
          ('pan_palta', 'Comida', 'pan con palta', 6, '08:06', ARRAY[5,10,16,23,29,41,52,64,74,86]),
          ('pan_palta', 'Comida', 'pan palta', 6.5, '08:21', ARRAY[7,19,27,39,57,76]),
          ('pan_pollo', 'Comida', 'pan con pollo', 6.5, '08:16', ARRAY[3,11,17,25,42,54,70,84]),
          ('marciano', 'Comida', 'marciano', 3, '16:10', ARRAY[2,6,15,22,27,40,58,69,86]),
          ('marciano', 'Comida', 'marciano fresa', 3, '16:45', ARRAY[10,19,24,49,75]),
          ('jugo', 'Comida', 'jugo naranja', 7, '11:25', ARRAY[4,11,17,23,38,58,66,84]),
          ('jugo', 'Comida', 'jugo de naranja', 7.5, '11:20', ARRAY[7,15,26,42,52,73]),
          ('jugo_caja', 'Mercado', 'jugo caja 1L', 7, '17:48', ARRAY[2,14,26,40,64]),
          ('copias', 'Educación', 'copias', 2, '15:08', ARRAY[4,14,21,28,41,55,69,83]),
          ('copias', 'Educación', 'fotocopias', 2.5, '16:22', ARRAY[10,19,26,45,75]),
          ('celular', 'Servicios', 'recarga', 5, '19:14', ARRAY[3,13,24,38,55,64,82]),
          ('celular', 'Servicios', 'recarga cel', 5, '20:25', ARRAY[8,18,29,46,76]),
          ('fulbito', 'Ocio', 'pichanga', 10, '20:12', ARRAY[4,11,18,25,39,53,67,81]),
          ('fulbito', 'Ocio', 'fulbito', 10, '20:21', ARRAY[8,22,36,50,64,78]),
          ('cancha', 'Comida', 'cancha', 5, '16:22', ARRAY[3,10,17,24,38,52,65,78]),
          ('tambo', 'Mercado', 'Tambo', 7, '17:46', ARRAY[1,10,23,39,53,69,81]),
          ('tambo', 'Mercado', 'TAMBO', 9, '20:02', ARRAY[5,16,28,36,52,66,84]),
          ('tambo', 'Mercado', 'tambo', 8, '12:47', ARRAY[8,20,26,42,55,74,88]),
          ('feria', 'Comida', 'chicha morada', 5, '14:21', ARRAY[10,11]),
          ('feria', 'Comida', 'chicha morada', 5, '15:43', ARRAY[10,11]),
          ('feria', 'Comida', 'chicha morada', 5, '17:12', ARRAY[10,11]),
          ('no_nota', NULL, 'yape', 4, '10:40', ARRAY[2,6,14,19,28,44,69]),
          ('no_nota', NULL, 'pago qr', 8, '20:30', ARRAY[3,11,22,38,66]),
          ('extras', 'Comida', 'chifa', 18, '20:40', ARRAY[4,25,50,74]),
          ('extras', 'Mercado', 'fruta', 16, '17:10', ARRAY[6,17,29,43,63]),
          ('extras', 'Mercado', 'arroz', 18, '19:48', ARRAY[8,27,55]),
          ('extras', 'Ocio', 'cine', 24, '20:16', ARRAY[16,46,76]),
          ('extras', 'Servicios', 'internet', 79, '20:47', ARRAY[2,32,62]),
          ('extras', 'Servicios', 'luz', 59.9, '10:50', ARRAY[12,42,73]),
          ('extras', 'Transporte', 'taxi', 16, '22:20', ARRAY[7,21,47,79]),
          ('extras', 'Salud', 'farmacia', 24, '16:48', ARRAY[5,35,67]),
          ('extras', 'Salud', 'paracetamol', 6, '12:12', ARRAY[8,18,49]),
          ('extras', 'Comida', 'tamal', 15, '08:30', ARRAY[4,12,22,28,40,57,71,86]),
          ('extras', 'Comida', 'tamal', 15.01, '08:35', ARRAY[17]),
          ('extras', 'Comida', 'empanada', 5, '10:12', ARRAY[9,23,39]),
          ('extras', 'Mercado', 'pan molde', 10, '18:55', ARRAY[4,20,41,62]),
          ('extras', 'Comida', 'pollo brasa', 32, '14:55', ARRAY[11,27,54,83]),
          ('extras', NULL, 'alquiler', 900, '09:00', ARRAY[1,31,61]),
          ('extras', NULL, NULL, 9, '17:30', ARRAY[12,37]),
          ('ingreso', NULL, 'sueldo', 2500, '10:00', ARRAY[2,32,62]),
          ('ingreso', NULL, 'reembolso', 12, '17:50', ARRAY[11]),
          ('ingreso', NULL, 'combi', 2.5, '10:30', ARRAY[14]),
          ('ingreso', NULL, 'cafe', 6, '12:15', ARRAY[8])
    )
    INSERT INTO public.movements(user_id, date, type, amount, category_id, description, created_at, updated_at)
    SELECT account_id, (cutoff - ages.age) + s.at_time::time,
           CASE WHEN s.habit = 'ingreso' THEN 'INCOME' ELSE 'EXPENSE' END,
           s.amount, c.id, s.note, localtimestamp, localtimestamp
    FROM series s
    CROSS JOIN LATERAL unnest(s.days_ago) AS ages(age)
    LEFT JOIN public.categories c ON c.user_id = account_id
        AND lower(trim(c.name)) = lower(s.category);

    GET DIAGNOSTICS loaded_count = ROW_COUNT;
    IF loaded_count <> 333 THEN
        RAISE EXCEPTION 'Se esperaban 333 filas, se prepararon %. Carga revertida', loaded_count;
    END IF;
    RAISE NOTICE 'D003: % movimientos; ventana % / %; usuario %',
        loaded_count, cutoff - 30, cutoff - 1, account_id;
END;
$d003$;

