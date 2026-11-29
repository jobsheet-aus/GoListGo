-- Tests run against synthetic accounts in a disposable database.
create temporary table conversion_fixture (owner_id uuid, other_id uuid, list_id uuid, item_id uuid, client_id uuid);
insert into conversion_fixture select gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid();
insert into auth.users(id,email) select owner_id,'owner@example.invalid' from conversion_fixture union all select other_id,'other@example.invalid' from conversion_fixture;
grant select on conversion_fixture to authenticated;
set local role authenticated;
DO $$
declare
 f record;
 result jsonb;
 payload jsonb;
 failed boolean;
 invalid_list uuid := gen_random_uuid();
 empty_list uuid := gen_random_uuid();
begin
 select * into f from conversion_fixture;
 perform set_config('request.jwt.claims', jsonb_build_object('sub',f.owner_id,'email','owner@example.invalid')::text,true);
 payload := jsonb_build_array(jsonb_build_object('id',f.item_id,'description','Original item','quantity',2,'completed',false,'position',10,'created_at',now(),'updated_at',now()));
 result := jsimplelist.create_online_list_atomic(f.list_id,'Original list','TODO',10,now(),now(),payload,f.client_id);
 if result->>'conversion_created' is distinct from 'true' or result->>'state' is distinct from 'active' or result#>>'{membership,role}' is distinct from 'owner' or result#>>'{items,0,id}' is distinct from f.item_id::text or result#>>'{items,0,created_by_user_id}' is distinct from f.owner_id::text then raise exception 'Creation snapshot incorrect'; end if;
 result := jsimplelist.create_online_list_atomic(f.list_id,'Changed name','TODO',99,now(),now(),'[]',f.client_id);
 if result->>'conversion_created' is distinct from 'false' or result#>>'{list,name}' is distinct from 'Original list' or result#>>'{items,0,id}' is distinct from f.item_id::text then raise exception 'Retry modified list'; end if;
 result := jsimplelist.create_online_list_atomic(empty_list,'Empty list','TODO',20,now(),now(),'[]',f.client_id);
 if result->>'conversion_created' is distinct from 'true' or jsonb_array_length(result->'items') <> 0 then raise exception 'Empty conversion failed'; end if;
 failed := false;
 begin
  perform jsimplelist.create_online_list_atomic(invalid_list,'Invalid list','TODO',30,now(),now(),payload,f.client_id);
 exception when unique_violation then failed := true;
 end;
 if not failed then raise exception 'Duplicate UUID accepted'; end if;
 if jsimplelist.get_list_sync_snapshot(invalid_list)->>'state' is distinct from 'not_found' then raise exception 'Failed conversion left a list'; end if;
 failed := false;
 begin
  perform jsimplelist.create_online_list_atomic(invalid_list,'Invalid list','TODO',30,now(),now(),jsonb_build_array((payload->0)||jsonb_build_object('id',gen_random_uuid(),'quantity',-1)),f.client_id);
 exception when check_violation then failed := true;
 end;
 if not failed or jsimplelist.get_list_sync_snapshot(invalid_list)->>'state' is distinct from 'not_found' then raise exception 'Invalid quantity not rolled back'; end if;
 perform set_config('request.jwt.claims', jsonb_build_object('sub',f.other_id)::text,true);
 failed := false;
 begin
  perform jsimplelist.create_online_list_atomic(f.list_id,'Other account','TODO',10,now(),now(),'[]',f.client_id);
 exception when raise_exception then failed := true;
 end;
 if not failed then raise exception 'Cross-account conversion accepted'; end if;
end $$;
reset role;
DO $$ begin
 if not exists(select 1 from jsimplelist.list_order_state s join conversion_fixture f on s.list_id=f.list_id where s.revision>0) then raise exception 'Order revision missing'; end if;
end $$;
-- Verify anonymous execution restrictions.
DO $$
BEGIN
    IF has_function_privilege(
        'anon',
        'jsimplelist.create_online_list_atomic(uuid,text,text,integer,timestamptz,timestamptz,jsonb,uuid)',
        'EXECUTE'
    ) THEN
        RAISE EXCEPTION 'Anonymous execution permitted';
    END IF;
END $$;

-- Verify that deleted lists cannot be restored by conversion.
UPDATE jsimplelist.lists
SET deleted_at = now()
WHERE id = (SELECT list_id FROM conversion_fixture);

SET LOCAL ROLE authenticated;

DO $$
DECLARE
    f record;
    failed boolean := false;
BEGIN
    SELECT * INTO f FROM conversion_fixture;

    PERFORM set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    BEGIN
        PERFORM jsimplelist.create_online_list_atomic(
            f.list_id, 'Deleted list', 'TODO', 10,
            now(), now(), '[]', f.client_id
        );
    EXCEPTION WHEN raise_exception THEN
        failed := true;
    END;

    IF NOT failed THEN
        RAISE EXCEPTION 'Deleted list conversion accepted';
    END IF;

    IF jsimplelist.get_list_sync_snapshot(f.list_id)->>'state'
        IS DISTINCT FROM 'deleted' THEN
        RAISE EXCEPTION 'Deleted list state modified';
    END IF;

    PERFORM set_config('request.jwt.claims', '{}', true);
    failed := false;

    BEGIN
        PERFORM jsimplelist.create_online_list_atomic(
            gen_random_uuid(), 'Unauthenticated list', 'TODO', 10,
            now(), now(), '[]', f.client_id
        );
    EXCEPTION WHEN raise_exception THEN
        failed := true;
    END;

    IF NOT failed THEN
        RAISE EXCEPTION 'Missing identity accepted';
    END IF;
END $$;

RESET ROLE;

SET LOCAL ROLE authenticated;

DO $$
DECLARE
    f record;
    result jsonb;
    payload jsonb;
    target_id uuid := gen_random_uuid();
    failed_id uuid := gen_random_uuid();
    item_id uuid := gen_random_uuid();
    failed boolean := false;
BEGIN
    SELECT * INTO f FROM conversion_fixture;

    PERFORM set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    payload := jsonb_build_array(
        jsonb_build_object(
            'id', item_id,
            'description', 'Original item',
            'quantity', 2,
            'completed', false,
            'position', 10,
            'created_at', now(),
            'updated_at', now()
        )
    );

    PERFORM jsimplelist.create_online_list_atomic(
        target_id, 'Retry test', 'TODO', 10,
        now(), now(), payload, f.client_id
    );

    UPDATE jsimplelist.items
    SET description = 'Edited online', quantity = 5
    WHERE id = item_id;

    result := jsimplelist.create_online_list_atomic(
        target_id, 'Retry test', 'TODO', 10,
        now(), now(), payload, f.client_id
    );

    IF result->>'conversion_created' IS DISTINCT FROM 'false'
        OR result#>>'{items,0,description}'
            IS DISTINCT FROM 'Edited online'
        OR result#>>'{items,0,quantity}' IS DISTINCT FROM '5'
    THEN
        RAISE EXCEPTION 'Retry overwrote online edits';
    END IF;

    payload := jsonb_build_array(
        (payload->0) || jsonb_build_object(
            'id', gen_random_uuid()
        ),
        (payload->0) || jsonb_build_object(
            'id', gen_random_uuid(),
            'quantity', -1
        )
    );

    BEGIN
        PERFORM jsimplelist.create_online_list_atomic(
            failed_id, 'Rollback test', 'TODO', 10,
            now(), now(), payload, f.client_id
        );
    EXCEPTION WHEN check_violation THEN
        failed := true;
    END;

    IF NOT failed OR
        jsimplelist.get_list_sync_snapshot(failed_id)->>'state'
            IS DISTINCT FROM 'not_found'
    THEN
        RAISE EXCEPTION 'Multi-item conversion not rolled back';
    END IF;
END $$;

RESET ROLE;
