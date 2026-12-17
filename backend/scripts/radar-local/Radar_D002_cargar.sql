-- pgAdmin: execute the entire file on LOCAL equio, with the backend stopped.
-- Replace NULL with the ID of a NEW disposable account (not ID 2).
-- Create exactly one of each named expense category in that account first.
DO $d002$
DECLARE
    account_id bigint := NULL;
    cutoff date;
    run_limit numeric;
    required_categories text[] := ARRAY['Comida', 'Mercado', 'Transporte', 'Educación'];
    missing_or_duplicate text;
    inserted_count integer;
BEGIN
    IF current_database() <> 'equio' OR
       (inet_server_addr() IS NOT NULL AND inet_server_addr() NOT IN ('127.0.0.1'::inet, '::1'::inet)) THEN
        RAISE EXCEPTION 'Se requiere equio en localhost';
    END IF;
    IF account_id IS NULL OR account_id <= 0 OR account_id = 2 THEN
        RAISE EXCEPTION 'Indica el ID de la cuenta desechable para D002 (no ID 2)';
    END IF;
    PERFORM set_config('app.current_user_id', account_id::text, true);
    PERFORM pg_advisory_xact_lock(761230, 2002);
    IF to_regclass('public.equio_radar_fixture_d002') IS NOT NULL THEN
        RAISE NOTICE 'D002 ya está cargado. No se insertó nada.';
        RETURN;
    END IF;
    SELECT (now() AT TIME ZONE r.timezone)::date, r.max_amount
    INTO cutoff, run_limit
    FROM public.radar_preferences r JOIN public.profiles p USING (user_id)
    WHERE r.user_id = account_id AND p.currency = 'PEN'
      AND r.max_amount_currency = 'PEN' AND r.frequency <> 'DISABLED';
    IF cutoff IS NULL OR run_limit IS DISTINCT FROM 15::numeric THEN
        RAISE EXCEPTION 'Activa Radar en la cuenta de prueba y fija el límite en S/ 15,00';
    END IF;
    IF EXISTS (SELECT 1 FROM public.movements WHERE user_id = account_id) THEN
        RAISE EXCEPTION 'Usa una cuenta sin movimientos; no mezcles D001 con D002';
    END IF;
    SELECT string_agg(required.name, ', ') INTO missing_or_duplicate
    FROM unnest(required_categories) AS required(name)
    WHERE (SELECT count(*) FROM public.categories c
           WHERE c.user_id = account_id AND lower(trim(c.name)) = lower(required.name)) <> 1;
    IF missing_or_duplicate IS NOT NULL THEN
        RAISE EXCEPTION 'Categorías ausentes o duplicadas: %', missing_or_duplicate;
    END IF;

    CREATE TABLE public.equio_radar_fixture_d002 (
        movement_id bigint PRIMARY KEY, fixture_user_id bigint NOT NULL, inserted_at timestamp NOT NULL
    );
    WITH series(kind, category, note, price, at_time, days_ago) AS (
        VALUES
          ('EXPENSE','Comida','emoliente',4.00,'07:20',ARRAY[3,9,16,24,34,43,54,64,74,84]),
          ('EXPENSE','Comida','emolientito',4.50,'07:32',ARRAY[5,20]),
          ('EXPENSE','Comida','emolinte',5.00,'07:12',ARRAY[7,27]),
          ('EXPENSE','Mercado','emoliente instantáneo bolsa 250 g',8.00,'18:15',ARRAY[10,26]),
          ('EXPENSE','Comida','tamal',6.00,'08:12',ARRAY[2,8,14,21,28]),
          ('EXPENSE','Comida','tamalito',6.50,'08:32',ARRAY[6,18]),
          ('EXPENSE','Transporte','combi a la chamba',2.50,'07:05',ARRAY[2,8,13,19,25]),
          ('EXPENSE','Transporte','pasje combi al trabajo',2.50,'07:08',ARRAY[4,23]),
          ('EXPENSE','Educación','copias del insti',2.50,'13:10',ARRAY[4,11,18,25]),
          ('EXPENSE','Comida','cancha serrana',15.00,'17:30',ARRAY[4,11,18,25]),
          ('EXPENSE','Comida','cancha serrana',15.01,'17:30',ARRAY[29]),
          ('EXPENSE','Comida','chicha morada feria',4.00,'13:15',ARRAY[6,7]),
          ('EXPENSE','Comida','chicha morada feria',4.00,'14:10',ARRAY[6,7]),
          ('EXPENSE','Comida','chicha morada feria',4.00,'15:05',ARRAY[6,7]),
          ('EXPENSE','Mercado','tambo',7.00,'18:25',ARRAY[5,12,19,26]),
          ('EXPENSE',NULL,'yape',4.00,'19:05',ARRAY[5,12,19,26]),
          ('EXPENSE','Mercado','arroz para la semana',28.00,'11:25',ARRAY[12,27]),
          ('INCOME',NULL,'emoliente',4.00,'12:05',ARRAY[4]),
          ('INCOME',NULL,'reembolso feria',12.00,'14:52',ARRAY[7])
    ), loaded AS (
        INSERT INTO public.movements(user_id, date, type, amount, category_id, description, created_at, updated_at)
        SELECT account_id, (cutoff - d.age) + s.at_time::time,
               s.kind, s.price, c.id, s.note, localtimestamp, localtimestamp
        FROM series s
        CROSS JOIN LATERAL unnest(s.days_ago) AS d(age)
        LEFT JOIN public.categories c ON c.user_id = account_id AND lower(trim(c.name)) = lower(s.category)
        RETURNING id, created_at
    )
    INSERT INTO public.equio_radar_fixture_d002
    SELECT id, account_id, created_at FROM loaded;
    GET DIAGNOSTICS inserted_count = ROW_COUNT;
    IF inserted_count <> 57 THEN
        RAISE EXCEPTION 'Carga incompleta: %, se esperaban 57', inserted_count;
    END IF;
    RAISE NOTICE 'D002: % movimientos para la cuenta %, ventana del informe % / %',
        inserted_count, account_id, cutoff - 30, cutoff - 1;
END;
$d002$;

