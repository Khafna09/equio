-- OPCIONAL: solo si decides REUTILIZAR una cuenta desechable (ej. cuenta 6 de D004)
-- en lugar de crear una cuenta nueva. Deten el backend antes de ejecutar.
-- Conserva radar_preferences, categories y radar_user_quota (NO borra contadores de cuota).
-- Bloquea cuentas 2 y 4, cuentas con presupuestos creados y cualquier base fuera de localhost.
DO $d005_clean$
DECLARE
    account_id bigint := NULL;
    account_email text := NULL;
    deleted_movements integer;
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
        RAISE EXCEPTION 'Indica el ID y correo exactos de la cuenta desechable a limpiar (no 2 ni 4)';
    END IF;

    PERFORM set_config('app.current_user_id', account_id::text, true);
    PERFORM pg_advisory_xact_lock(761230, 2005);

    IF EXISTS (SELECT 1 FROM public.budgets b WHERE b.user_id = account_id) THEN
        RAISE EXCEPTION 'La cuenta tiene presupuestos; crea una cuenta nueva desechable para no desincronizar saldos';
    END IF;

    DELETE FROM public.radar_notification_items WHERE user_id = account_id;
    DELETE FROM public.radar_notifications WHERE user_id = account_id;
    DELETE FROM public.radar_evaluations WHERE user_id = account_id;
    DELETE FROM public.radar_pattern_exclusions WHERE user_id = account_id;
    DELETE FROM public.radar_pattern_states WHERE user_id = account_id;
    DELETE FROM public.radar_semantic_decisions WHERE user_id = account_id;
    DELETE FROM public.movements WHERE user_id = account_id;
    GET DIAGNOSTICS deleted_movements = ROW_COUNT;

    RAISE NOTICE 'Cuenta % limpiada (% movimientos eliminados). Preferencias, categorias y radar_user_quota conservados.',
        account_id, deleted_movements;
END;
$d005_clean$;
