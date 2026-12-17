-- pgAdmin, database equio on localhost. Stop the backend before loading.
-- Set the email of disposable user 6. Run the entire block, not a selected fragment.
DO $d004$
DECLARE
    account_id constant bigint := 6;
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
    IF account_email IS NULL OR NOT EXISTS (
           SELECT 1 FROM public.users u WHERE u.id = account_id
           AND lower(u.email) = lower(trim(account_email))
       ) THEN
        RAISE EXCEPTION 'El correo debe pertenecer al usuario de prueba 6';
    END IF;
    PERFORM set_config('app.current_user_id', account_id::text, true);
    PERFORM pg_advisory_xact_lock(761230, 2004);
    IF EXISTS (SELECT 1 FROM public.movements m WHERE m.user_id = account_id) THEN
        RAISE EXCEPTION 'La cuenta ya tiene movimientos. No se inserto nada';
    END IF;

    SELECT (now() AT TIME ZONE r.timezone)::date INTO cutoff
    FROM public.radar_preferences r JOIN public.profiles p USING (user_id)
    WHERE r.user_id = account_id AND p.currency = 'PEN'
      AND r.max_amount_currency = 'PEN' AND r.max_amount = 15
      AND r.frequency <> 'DISABLED';
    IF cutoff IS NULL THEN
        RAISE EXCEPTION 'Activa Radar, usa PEN y fija el limite en S/ 15,00 antes de cargar D004';
    END IF;

    SELECT string_agg(req.name, ', ') INTO missing_categories
    FROM unnest(required_categories) AS req(name)
    WHERE (SELECT count(*) FROM public.categories c
           WHERE c.user_id = account_id AND lower(trim(c.name)) = lower(req.name)) <> 1;
    IF missing_categories IS NOT NULL THEN
        RAISE EXCEPTION 'Faltan o estan duplicadas: %', missing_categories;
    END IF;

    WITH series(kind, category, note, amount, at_time, days_ago) AS (
        VALUES
          ('EXPENSE', 'Comida', 'sánguche pollo', 6, '12:00', ARRAY[1,4,12,15,23,26,31,39,48,65,82]),
          ('EXPENSE', 'Comida', 'sanguche de pollo', 6.5, '13:11', ARRAY[8,11,19,30,35,44,61,78]),
          ('EXPENSE', 'Transporte', 'mototaxi', 3, '09:22', ARRAY[2,7,10,15,18,21,26,29,31,48,57,65,74,82]),
          ('EXPENSE', 'Transporte', 'pasaje mototaxi', 3, '07:33', ARRAY[3,6,14,22,25,44,61,70,78,87]),
          ('EXPENSE', 'Transporte', 'estacionamiento', 5, '08:44', ARRAY[2,10,13,21,29,31,40,57,74,83]),
          ('EXPENSE', 'Transporte', 'parqueo', 5, '09:55', ARRAY[6,9,17,28,36,53,70,87]),
          ('EXPENSE', 'Transporte', 'bici pública', 4, '07:06', ARRAY[5,13,16,24,27,40,49,57,66,83]),
          ('EXPENSE', 'Transporte', 'bicicleta pública', 4, '08:17', ARRAY[1,12,20,23,36,53,62,79]),
          ('EXPENSE', 'Comida', 'helado', 6, '14:28', ARRAY[8,11,19,27,30,32,49,66,75,83]),
          ('EXPENSE', 'Comida', 'helado de lúcuma', 6, '12:39', ARRAY[4,7,15,26,45,62,79,88]),
          ('EXPENSE', 'Educación', 'impresión separata', 2, '15:50', ARRAY[3,11,14,22,25,32,41,49,58,75]),
          ('EXPENSE', 'Educación', 'impresiones separatas', 2.5, '16:01', ARRAY[10,18,21,29,45,54,62,71,88]),
          ('EXPENSE', 'Comida', 'chifles', 4, '12:12', ARRAY[6,9,17,20,25,28,41,58,67,75,84]),
          ('EXPENSE', 'Comida', 'chifles salados', 4.5, '13:23', ARRAY[2,5,13,24,37,54,71,80]),
          ('EXPENSE', 'Comida', 'agua gas', 3, '14:34', ARRAY[1,9,12,20,23,33,41,50,67,84]),
          ('EXPENSE', 'Comida', 'agua con gas', 3.5, '12:45', ARRAY[8,16,19,27,37,46,63,80]),
          ('EXPENSE', 'Comida', 'refresco', 5, '13:56', ARRAY[4,7,15,23,26,33,50,59,67,76]),
          ('EXPENSE', 'Comida', 'limonada', 5, '14:07', ARRAY[3,11,22,30,46,63,72,89]),
          ('EXPENSE', 'Comida', 'desayuno', 9, '12:18', ARRAY[7,10,18,21,29,42,59,76,85]),
          ('EXPENSE', 'Comida', 'pan con huevo', 9, '13:29', ARRAY[6,14,17,25,38,46,55,72,89]),
          ('EXPENSE', 'Servicios', 'recarga', 5, '20:40', ARRAY[2,5,13,21,24,42,51,59,68,85]),
          ('EXPENSE', 'Servicios', 'saldo celular', 5, '18:51', ARRAY[1,9,20,28,38,55,64,72,81]),
          ('EXPENSE', 'Transporte', 'gasolina', 12, '08:02', ARRAY[5,8,16,27,34,51,68,77]),
          ('EXPENSE', 'Transporte', 'combustible', 12, '09:13', ARRAY[4,12,15,23,47,64,81,90]),
          ('EXPENSE', 'Comida', 'sánguche pavo', 6, '12:24', ARRAY[3,11,19,22,30,34,43,60,77]),
          ('EXPENSE', 'Comida', 'pollo frito', 12, '13:35', ARRAY[7,18,26,47,56,73,90]),
          ('EXPENSE', 'Mercado', 'helado caja 1L', 6, '19:46', ARRAY[3,6,14,25,43,60,69,86]),
          ('EXPENSE', 'Educación', 'separata', 2.5, '14:57', ARRAY[2,10,13,21,39,56,73,82]),
          ('EXPENSE', 'Transporte', 'recarga bus', 5, '08:08', ARRAY[1,9,17,20,28,35,43,52,69,86]),
          ('EXPENSE', 'Transporte', 'lavado moto', 3, '09:19', ARRAY[5,16,24,27,39,48,65,82]),
          ('EXPENSE', 'Mercado', 'agua bidón', 3.5, '17:30', ARRAY[1,4,12,15,23,35,52,61,78]),
          ('EXPENSE', 'Mercado', 'Tambo', 8, '18:41', ARRAY[8,11,19,30,31,48,65,74]),
          ('EXPENSE', 'Mercado', 'TAMBO', 8, '19:52', ARRAY[7,15,18,26,44,61,78,87]),
          ('EXPENSE', 'Mercado', 'fruta', 14, '17:03', ARRAY[3,14,22,25,31,40,48,57,74]),
          ('EXPENSE', 'Mercado', 'huevos', 15, '18:14', ARRAY[10,21,29,53,70,87]),
          ('EXPENSE', 'Mercado', 'arroz', 16, '19:25', ARRAY[6,17,40,57,66,83]),
          ('EXPENSE', 'Mercado', 'pan molde', 9, '17:36', ARRAY[5,13,16,24,36,53,70,79]),
          ('EXPENSE', 'Mercado', 'leche', 5.5, '18:47', ARRAY[1,12,20,23,32,49,66,83]),
          ('EXPENSE', 'Mercado', 'yogurt griego', 8, '19:58', ARRAY[8,19,27,36,45,62,79]),
          ('EXPENSE', 'Comida', 'pollo brasa', 29, '12:09', ARRAY[4,15,32,49,58,75]),
          ('EXPENSE', 'Comida', 'emoliente', 4, '13:20', ARRAY[3,11,14,22,25,45,62,71,88]),
          ('EXPENSE', 'Comida', 'tequeños', 8, '14:31', ARRAY[10,18,21,29,32,41,58,75,84]),
          ('EXPENSE', 'Comida', 'café pasado', 6, '12:42', ARRAY[6,17,25,28,37,54,71,88]),
          ('EXPENSE', 'Comida', 'cafe pasado', 6, '13:53', ARRAY[2,13,24,50,67,84]),
          ('EXPENSE', 'Comida', 'chifa', 22, '14:04', ARRAY[1,9,20,37,54,63,80]),
          ('EXPENSE', 'Comida', 'anticuchos', 15, '12:15', ARRAY[16,27,33,50,67,76]),
          ('EXPENSE', 'Comida', 'anticuchos', 15.01, '13:26', ARRAY[18]),
          ('EXPENSE', 'Comida', 'mazamorra', 4, '14:37', ARRAY[10,10,10,11,11,11]),
          ('EXPENSE', 'Salud', 'farmacia', 25, '15:48', ARRAY[7,18,29,46,55,72,89]),
          ('EXPENSE', 'Salud', 'curitas', 4.5, '16:59', ARRAY[6,14,25,42,59,68,85]),
          ('EXPENSE', 'Salud', 'pastillas garganta', 8, '17:10', ARRAY[2,13,21,38,55,72,81]),
          ('EXPENSE', 'Educación', 'lapicero', 2.5, '14:21', ARRAY[1,9,20,28,34,51,68,85]),
          ('EXPENSE', 'Educación', 'cuaderno', 8, '15:32', ARRAY[5,16,27,38,47,64,81]),
          ('EXPENSE', 'Servicios', 'luz', 63, '20:43', ARRAY[12,60,77]),
          ('EXPENSE', 'Servicios', 'internet', 79, '18:54', ARRAY[19,73,90]),
          ('EXPENSE', 'Servicios', 'lavandería', 12, '19:05', ARRAY[7,10,18,26,29,43,60,77,86]),
          ('EXPENSE', 'Ocio', 'cine', 19, '18:16', ARRAY[3,14,25,39,56,73,90]),
          ('EXPENSE', 'Ocio', 'cancha fútbol', 10, '16:27', ARRAY[2,10,13,21,43,52,69,86]),
          ('EXPENSE', 'Ocio', 'piscina', 12, '17:38', ARRAY[17,28,39,56,65,82]),
          ('EXPENSE', NULL, 'yape', 5, '18:49', ARRAY[5,8,16,19,24,27,35,52,69,78]),
          ('EXPENSE', NULL, 'pago qr', 5, '16:00', ARRAY[1,4,12,15,23,31,48,65,82]),
          ('EXPENSE', NULL, NULL, 6, '17:11', ARRAY[8,11,19,22,30,35,44,61,78]),
          ('EXPENSE', NULL, 'alquiler', 950, '18:22', ARRAY[15,57,74]),
          ('INCOME', NULL, 'sueldo', 2800, '16:33', ARRAY[22,70,87]),
          ('INCOME', NULL, 'reembolso', 18, '17:44', ARRAY[29,83]),
          ('INCOME', NULL, 'mototaxi', 3, '18:55', ARRAY[6]),
          ('INCOME', NULL, 'chifles', 4, '16:06', ARRAY[13])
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
    IF loaded_count <> 511 THEN
        RAISE EXCEPTION 'Se esperaban 511 filas, se prepararon %. Carga revertida', loaded_count;
    END IF;
    RAISE NOTICE 'D004: % movimientos; ventana % / %; usuario %',
        loaded_count, cutoff - 30, cutoff - 1, account_id;
END;
$d004$;
