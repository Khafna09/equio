-- pgAdmin: execute entire file on LOCAL equio with backend stopped.
-- Removes only the unedited D002 extension from account 4.
DO $d002_peru$
DECLARE
    account_id constant bigint := 4;
    removed_count integer;
BEGIN
    IF current_database() <> 'equio' OR
       (inet_server_addr() IS NOT NULL AND inet_server_addr() NOT IN ('127.0.0.1'::inet, '::1'::inet)) THEN
        RAISE EXCEPTION 'Se requiere equio en localhost';
    END IF;
    PERFORM set_config('app.current_user_id', account_id::text, true);
    PERFORM pg_advisory_xact_lock(761230, 2002);
    IF to_regclass('public.equio_radar_fixture_d002_peru') IS NULL THEN
        RAISE NOTICE 'No está cargada la ampliación de D002';
        RETURN;
    END IF;
    DELETE FROM public.movements m USING public.equio_radar_fixture_d002_peru f
    WHERE m.user_id = account_id AND m.id = f.movement_id
      AND m.source = 'MANUAL' AND m.version = 0
      AND m.created_at = f.inserted_at AND m.updated_at = f.inserted_at;
    GET DIAGNOSTICS removed_count = ROW_COUNT;
    IF EXISTS (SELECT 1 FROM public.movements m JOIN public.equio_radar_fixture_d002_peru f ON m.id = f.movement_id
               WHERE m.user_id = account_id) THEN
        RAISE EXCEPTION 'Hay movimientos de la ampliación modificados. Se canceló toda la limpieza.';
    END IF;
    DROP TABLE public.equio_radar_fixture_d002_peru;
    RAISE NOTICE 'Retirados % movimientos de la ampliación. Se conserva D002 original.', removed_count;
END;
$d002_peru$;

