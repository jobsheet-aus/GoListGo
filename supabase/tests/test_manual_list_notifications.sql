
-- Manual shared-list notification authority,
-- recipient selection, idempotency and rate limiting.

savepoint manual_notification_tests;

do $$
declare
    owner_id uuid := gen_random_uuid();
    member_id uuid := gen_random_uuid();
    second_member_id uuid := gen_random_uuid();
    former_member_id uuid := gen_random_uuid();
    outsider_id uuid := gen_random_uuid();

    shared_list_id uuid := gen_random_uuid();
    private_list_id uuid := gen_random_uuid();

    owner_request_id uuid := gen_random_uuid();
    member_request_id uuid := gen_random_uuid();

    result jsonb;
    rejected boolean;
    notification_count integer;
    outbox_count integer;
    request_count integer;

begin
    insert into auth.users (
        id,
        email,
        email_confirmed_at,
        created_at
    )
    select
        account_id,
        account_id::text || '@example.com',
        now(),
        now()
    from unnest(array[
        owner_id,
        member_id,
        second_member_id,
        former_member_id,
        outsider_id
    ]) as accounts(account_id);


    -- Create lists through the authoritative RPC.

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', owner_id)::text,
        true
    );

    perform jsimplelist.create_online_list_atomic(
        shared_list_id,
        'Shared notification test',
        'TODO',
        0,
        now(),
        now(),
        '[]'::jsonb,
        gen_random_uuid()
    );

    perform jsimplelist.create_online_list_atomic(
        private_list_id,
        'Private notification test',
        'TODO',
        10,
        now(),
        now(),
        '[]'::jsonb,
        gen_random_uuid()
    );


    insert into jsimplelist.list_members (
        list_id,
        user_id,
        role,
        position,
        joined_at,
        removed_at
    )
    values
        (
            shared_list_id,
            member_id,
            'member',
            0,
            now(),
            null
        ),
        (
            shared_list_id,
            second_member_id,
            'member',
            0,
            now(),
            null
        ),
        (
            shared_list_id,
            former_member_id,
            'member',
            0,
            now(),
            now()
        );


    -- A list without other members must not
    -- consume the notification allowance.

    result := jsimplelist.notify_list_members(
        auth.uid(), private_list_id,
        gen_random_uuid()
    );

    if result is distinct from jsonb_build_object(
        'status', 'no_recipients',
        'recipient_count', 0
    ) then
        raise exception 'Unexpected empty recipient result: %', result;
    end if;

    if exists (
        select 1
        from jsimplelist_private.list_notification_requests r
        where r.list_id = private_list_id
    ) then
        raise exception 'Empty notification consumed allowance';
    end if;

    raise notice 'PASS: empty recipient handling';


    -- Owner notification must reach only active
    -- members other than the sender.

    result := jsimplelist.notify_list_members(
        auth.uid(), shared_list_id,
        owner_request_id
    );

    if result is distinct from jsonb_build_object(
        'status', 'queued',
        'recipient_count', 2
    ) then
        raise exception 'Unexpected owner notification result: %', result;
    end if;

    select count(*)
    into notification_count
    from jsimplelist.notifications n
    where n.list_id = shared_list_id
      and n.event_type = 'list_updated';

    if notification_count <> 2 then
        raise exception 'Incorrect notification fan-out';
    end if;

    if exists (
        select 1
        from jsimplelist.notifications n
        where n.list_id = shared_list_id
          and n.event_type = 'list_updated'
          and n.recipient_user_id not in (
              member_id,
              second_member_id
          )
    ) then
        raise exception 'Ineligible recipient received notification';
    end if;

    if exists (
        select 1
        from jsimplelist.notifications n
        where n.list_id = shared_list_id
          and n.event_type = 'list_updated'
          and (
              n.actor_user_id is distinct from owner_id
              or n.list_name <> 'Shared notification test'
          )
    ) then
        raise exception 'Incorrect authoritative notification content';
    end if;

    select count(*)
    into outbox_count
    from jsimplelist.push_outbox p
    where p.list_id = shared_list_id
      and p.event_type = 'list_updated';

    if outbox_count <> notification_count then
        raise exception 'Notification outbox fan-out mismatch';
    end if;

    raise notice 'PASS: owner notification and durable fan-out';


    -- Retrying a committed request must not
    -- create additional notifications.

    result := jsimplelist.notify_list_members(
        auth.uid(), shared_list_id,
        owner_request_id
    );

    if result is distinct from jsonb_build_object(
        'status', 'already_queued',
        'recipient_count', 2
    ) then
        raise exception 'Unexpected retry result: %', result;
    end if;

    if (
        select count(*)
        from jsimplelist.notifications n
        where n.list_id = shared_list_id
          and n.event_type = 'list_updated'
    ) <> notification_count then
        raise exception 'Notification retry generated duplicates';
    end if;

    if (
        select count(*)
        from jsimplelist.push_outbox p
        where p.list_id = shared_list_id
          and p.event_type = 'list_updated'
    ) <> outbox_count then
        raise exception 'Notification retry generated duplicate delivery jobs';
    end if;

    raise notice 'PASS: notification request idempotency';


    -- New request during the cooldown is rejected.

    rejected := false;

    begin
        perform jsimplelist.notify_list_members(
            auth.uid(), shared_list_id,
            gen_random_uuid()
        );
    exception when others then
        if sqlerrm <>
            'Please wait before notifying this list again'
        then
            raise;
        end if;

        rejected := true;
    end;

    if not rejected then
        raise exception 'Notification cooldown was bypassed';
    end if;

    raise notice 'PASS: per-list notification cooldown';


    -- An accepted member can notify the owner
    -- and other active members.

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', member_id)::text,
        true
    );

    result := jsimplelist.notify_list_members(
        auth.uid(), shared_list_id,
        member_request_id
    );

    if result is distinct from jsonb_build_object(
        'status', 'queued',
        'recipient_count', 2
    ) then
        raise exception 'Unexpected member notification result: %', result;
    end if;

    if (
        select count(*)
        from jsimplelist.notifications n
        where n.list_id = shared_list_id
          and n.event_type = 'list_updated'
          and n.actor_user_id = member_id
          and n.recipient_user_id in (
              owner_id,
              second_member_id
          )
    ) <> 2 then
        raise exception 'Member notification recipients incorrect';
    end if;

    raise notice 'PASS: accepted member notification';


    -- Request identities cannot be reused by
    -- another account.

    rejected := false;

    begin
        perform jsimplelist.notify_list_members(
            auth.uid(), shared_list_id,
            owner_request_id
        );
    exception when others then
        if sqlerrm <>
            'Notification request identity mismatch'
        then
            raise;
        end if;

        rejected := true;
    end;

    if not rejected then
        raise exception 'Foreign request identity accepted';
    end if;

    raise notice 'PASS: request identity isolation';


    -- Former members and unrelated accounts
    -- cannot send list notifications.

    foreach former_member_id in array array[
        former_member_id,
        outsider_id
    ]
    loop
        perform set_config(
            'request.jwt.claims',
        jsonb_build_object('sub', former_member_id)::text,
            true
        );

        rejected := false;

        begin
            perform jsimplelist.notify_list_members(
                auth.uid(), shared_list_id,
                gen_random_uuid()
            );
        exception when others then
            if sqlerrm <>
                'List not found or access denied'
            then
                raise;
            end if;

            rejected := true;
        end;

        if not rejected then
            raise exception 'Unauthorised notification accepted';
        end if;
    end loop;

    raise notice 'PASS: former member and outsider isolation';


    -- Unverified accounts cannot send notifications.

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', member_id)::text,
        true
    );

    update auth.users
    set email_confirmed_at = null
    where id = member_id;

    rejected := false;

    begin
        perform jsimplelist.notify_list_members(
            auth.uid(), shared_list_id,
            gen_random_uuid()
        );
    exception when others then
        if sqlerrm <>
            'Verified email address required'
        then
            raise;
        end if;

        rejected := true;
    end;

    if not rejected then
        raise exception 'Unverified sender accepted';
    end if;

    update auth.users
    set email_confirmed_at = now()
    where id = member_id;

    raise notice 'PASS: verified sender requirement';


    -- Rejected requests must not create extra
    -- notifications, delivery jobs or ledger records.

    select count(*)
    into request_count
    from jsimplelist_private.list_notification_requests r
    where r.list_id = shared_list_id;

    if request_count <> 2 then
        raise exception 'Rejected request changed notification ledger';
    end if;

    if (
        select count(*)
        from jsimplelist.notifications n
        where n.list_id = shared_list_id
          and n.event_type = 'list_updated'
    ) <> 4 then
        raise exception 'Rejected request generated notifications';
    end if;

    if (
        select count(*)
        from jsimplelist.push_outbox p
        where p.list_id = shared_list_id
          and p.event_type = 'list_updated'
    ) <> 4 then
        raise exception 'Rejected request generated delivery jobs';
    end if;

    raise notice 'PASS: rejected requests preserve notification state';


    -- Exercise the sender-wide daily limit.
    -- Existing ledger entries represent requests
    -- already made earlier in the rolling window.

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', owner_id)::text,
        true
    );

    update jsimplelist_private.list_notification_requests r
    set created_at = now() - interval '2 hours'
    where r.sender_user_id = owner_id;

    insert into jsimplelist_private.list_notification_requests (
        request_id,
        sender_user_id,
        list_id,
        recipient_count,
        created_at
    )
    select
        gen_random_uuid(),
        owner_id,
        shared_list_id,
        2,
        now() - interval '2 hours'
    from generate_series(1, 49);

    rejected := false;

    begin
        perform jsimplelist.notify_list_members(
            auth.uid(), shared_list_id,
            gen_random_uuid()
        );
    exception when others then
        if sqlerrm <> 'Daily notification limit reached' then
            raise;
        end if;

        rejected := true;
    end;

    if not rejected then
        raise exception 'Daily notification limit bypassed';
    end if;

    raise notice 'PASS: sender-wide daily notification limit';


    -- Verify application privileges.

    if has_function_privilege(
        'anon',
        'jsimplelist.notify_list_members(uuid,uuid,uuid)',
        'EXECUTE'
    ) then
        raise exception 'Anonymous notification execution permitted';
    end if;

    if not has_function_privilege(
        'authenticated',
        'jsimplelist.notify_list_members(uuid,uuid,uuid)',
        'EXECUTE'
    ) then
        raise exception 'Authenticated notification execution unavailable';
    end if;

    if has_table_privilege(
        'authenticated',
        'jsimplelist.notifications',
        'INSERT'
    ) then
        raise exception 'Direct notification insertion permitted';
    end if;

    if has_table_privilege(
        'authenticated',
        'jsimplelist.push_outbox',
        'INSERT'
    ) then
        raise exception 'Direct outbox insertion permitted';
    end if;

    if has_table_privilege(
        'authenticated',
        'jsimplelist_private.list_notification_requests',
        'SELECT,INSERT,UPDATE,DELETE'
    ) then
        raise exception 'Private notification ledger accessible';
    end if;

    raise notice 'PASS: notification authority and ledger protection';

end;
$$;

rollback to savepoint manual_notification_tests;

release savepoint manual_notification_tests;
