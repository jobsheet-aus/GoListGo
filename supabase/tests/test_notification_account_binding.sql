savepoint notification_account_binding_tests;

do $$
declare
    account_id uuid := gen_random_uuid();
    other_account_id uuid := gen_random_uuid();
    rejected boolean := false;

begin

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', account_id
        )::text,
        true
    );

    begin
        perform jsimplelist.notify_list_members(
            other_account_id,
            gen_random_uuid(),
            gen_random_uuid()
        );

    exception when others then
        if sqlerrm <> 'Notification account changed' then
            raise;
        end if;

        rejected := true;
    end;

    if not rejected then
        raise exception 'Foreign notification account accepted';
    end if;

    raise notice 'PASS: notification account mismatch rejected';


    rejected := false;

    begin
        perform jsimplelist.notify_list_members(
            null::uuid,
            gen_random_uuid(),
            gen_random_uuid()
        );

    exception when others then
        if sqlerrm <> 'Notification account changed' then
            raise;
        end if;

        rejected := true;
    end;

    if not rejected then
        raise exception 'Missing notification account accepted';
    end if;

    raise notice 'PASS: notification account identity required';


    if has_function_privilege(
        'authenticated',
        'jsimplelist.notify_list_members(uuid,uuid)',
        'EXECUTE'
    ) or has_function_privilege(
        'anon',
        'jsimplelist.notify_list_members(uuid,uuid)',
        'EXECUTE'
    ) then
        raise exception 'Unbound notification authority remains exposed';
    end if;

    if not has_function_privilege(
        'authenticated',
        'jsimplelist.notify_list_members(uuid,uuid,uuid)',
        'EXECUTE'
    ) or has_function_privilege(
        'anon',
        'jsimplelist.notify_list_members(uuid,uuid,uuid)',
        'EXECUTE'
    ) then
        raise exception 'Incorrect account-bound notification authority';
    end if;

    raise notice 'PASS: exclusive account-bound notification authority';

end;
$$;

rollback to savepoint notification_account_binding_tests;

release savepoint notification_account_binding_tests;
