
-- Verify exclusive notification delivery claims,
-- retry handling, access revocation and worker authority.

savepoint notification_delivery_tests;

do $$
declare
    owner_id uuid := gen_random_uuid();
    member_id uuid := gen_random_uuid();
    shared_list_id uuid := gen_random_uuid();

    first_job jsimplelist.push_outbox%rowtype;
    second_job jsimplelist.push_outbox%rowtype;

    result jsonb;
    recorded boolean;

begin

    -- Isolate this fixture from previously queued
    -- notifications in the disposable test database.

    update jsimplelist.push_outbox
    set cancelled_at = clock_timestamp()
    where sent_at is null
      and cancelled_at is null;


    insert into auth.users (
        id,
        email,
        email_confirmed_at,
        created_at
    )
    select
        account_id,
        account_id::text || '@example.invalid',
        now(),
        now()
    from unnest(array[
        owner_id,
        member_id
    ]) as accounts(account_id);


    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', owner_id
        )::text,
        true
    );


    perform jsimplelist.create_online_list_atomic(
        shared_list_id,
        'Notification delivery test',
        'TODO',
        0,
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
        joined_at
    )
    values (
        shared_list_id,
        member_id,
        'member',
        0,
        now()
    );


    result := jsimplelist.notify_list_members(
        auth.uid(), shared_list_id,
        gen_random_uuid()
    );

    if result->>'status' is distinct from 'queued' then
        raise exception 'Notification fixture could not be queued';
    end if;


    -- Claim the notification.

    select *
    into first_job
    from jsimplelist.claim_notification_delivery();

    if not found
       or first_job.list_id is distinct from shared_list_id
       or first_job.recipient_user_id is distinct from member_id
       or first_job.claim_token is null
       or first_job.attempt_count <> 1
    then
        raise exception 'Incorrect initial delivery claim';
    end if;


    if jsimplelist.validate_notification_delivery(
        first_job.id,
        first_job.claim_token
    ) is distinct from true then
        raise exception 'Valid delivery claim rejected';
    end if;


    -- An active claim must not be issued again.

    if exists (
        select 1
        from jsimplelist.claim_notification_delivery()
    ) then
        raise exception 'Active delivery claim issued twice';
    end if;

    raise notice 'PASS: exclusive notification delivery claim';


    -- Incorrect claim tokens cannot finish jobs.

    recorded := jsimplelist.finish_notification_delivery(
        first_job.id,
        gen_random_uuid(),
        'sent',
        'push',
        null
    );

    if recorded is distinct from false then
        raise exception 'Foreign delivery token accepted';
    end if;


    if jsimplelist.validate_notification_delivery(
        first_job.id,
        gen_random_uuid()
    ) is distinct from false then
        raise exception 'Foreign delivery token validated';
    end if;

    raise notice 'PASS: delivery token isolation';


    -- A temporary failure releases the claim and
    -- defers subsequent delivery attempts.

    recorded := jsimplelist.finish_notification_delivery(
        first_job.id,
        first_job.claim_token,
        'retry',
        null,
        'Temporary provider failure'
    );

    if recorded is distinct from true then
        raise exception 'Delivery retry could not be recorded';
    end if;


    if exists (
        select 1
        from jsimplelist.claim_notification_delivery()
    ) then
        raise exception 'Deferred notification reclaimed immediately';
    end if;


    if not exists (
        select 1
        from jsimplelist.push_outbox o
        where o.id = first_job.id
          and o.sent_at is null
          and o.cancelled_at is null
          and o.claim_token is null
          and o.next_attempt_at > clock_timestamp()
          and o.last_error = 'Temporary provider failure'
    ) then
        raise exception 'Incorrect retry state';
    end if;

    raise notice 'PASS: temporary delivery failure and retry deferral';


    -- Simulate arrival of the next retry interval.

    update jsimplelist.push_outbox
    set next_attempt_at =
        clock_timestamp() - interval '1 second'
    where id = first_job.id;


    select *
    into second_job
    from jsimplelist.claim_notification_delivery();

    if not found
       or second_job.id is distinct from first_job.id
       or second_job.claim_token is null
       or second_job.claim_token = first_job.claim_token
       or second_job.attempt_count <> 2
    then
        raise exception 'Incorrect notification retry claim';
    end if;


    -- An earlier worker must not overwrite the
    -- outcome of a subsequent delivery claim.

    recorded := jsimplelist.finish_notification_delivery(
        first_job.id,
        first_job.claim_token,
        'sent',
        'push',
        null
    );

    if recorded is distinct from false then
        raise exception 'Superseded delivery token accepted';
    end if;

    raise notice 'PASS: retry claim identity and stale worker protection';


    -- Simulate a worker terminating without
    -- recording a delivery outcome.

    update jsimplelist.push_outbox
    set claimed_until =
        clock_timestamp() - interval '1 second'
    where id = second_job.id;


    if jsimplelist.validate_notification_delivery(
        second_job.id,
        second_job.claim_token
    ) is distinct from false then
        raise exception 'Expired delivery claim remains valid';
    end if;


    select *
    into first_job
    from jsimplelist.claim_notification_delivery();

    if not found
       or first_job.id is distinct from second_job.id
       or first_job.claim_token is null
       or first_job.claim_token = second_job.claim_token
       or first_job.attempt_count <> 3
    then
        raise exception 'Expired delivery claim not recovered';
    end if;

    raise notice 'PASS: expired delivery claim recovery';


    -- Successful delivery is terminal.

    recorded := jsimplelist.finish_notification_delivery(
        first_job.id,
        first_job.claim_token,
        'sent',
        'push',
        null
    );

    if recorded is distinct from true then
        raise exception 'Successful delivery not recorded';
    end if;


    if not exists (
        select 1
        from jsimplelist.push_outbox o
        where o.id = first_job.id
          and o.sent_at is not null
          and o.delivery_channel = 'push'
          and o.cancelled_at is null
          and o.claim_token is null
          and o.claimed_until is null
          and o.last_error is null
    ) then
        raise exception 'Incorrect successful delivery state';
    end if;


    if exists (
        select 1
        from jsimplelist.claim_notification_delivery()
    ) then
        raise exception 'Completed notification reclaimed';
    end if;

    raise notice 'PASS: terminal successful delivery';


    -- Create another notification outside the
    -- per-list notification cooldown.

    update jsimplelist_private.list_notification_requests r
    set created_at =
        clock_timestamp() - interval '2 minutes'
    where r.list_id = shared_list_id;


    perform jsimplelist.notify_list_members(
        auth.uid(), shared_list_id,
        gen_random_uuid()
    );


    select *
    into first_job
    from jsimplelist.claim_notification_delivery();

    if not found
       or first_job.list_id is distinct from shared_list_id
    then
        raise exception 'Revocation fixture could not be claimed';
    end if;


    -- Revoke membership after claiming the job
    -- but before attempting external delivery.

    update jsimplelist.list_members m
    set removed_at = clock_timestamp()
    where m.list_id = shared_list_id
      and m.user_id = member_id;


    if jsimplelist.validate_notification_delivery(
        first_job.id,
        first_job.claim_token
    ) is distinct from false then
        raise exception 'Revoked recipient delivery remains authorised';
    end if;


    recorded := jsimplelist.finish_notification_delivery(
        first_job.id,
        first_job.claim_token,
        'cancelled',
        null,
        'Notification access no longer available'
    );

    if recorded is distinct from true then
        raise exception 'Revoked notification not cancelled';
    end if;

    raise notice 'PASS: membership revocation before delivery';


    -- Restore membership and queue a fresh job.

    update jsimplelist.list_members m
    set removed_at = null
    where m.list_id = shared_list_id
      and m.user_id = member_id;


    update jsimplelist_private.list_notification_requests r
    set created_at =
        clock_timestamp() - interval '2 minutes'
    where r.list_id = shared_list_id;


    perform jsimplelist.notify_list_members(
        auth.uid(), shared_list_id,
        gen_random_uuid()
    );


    -- Revoke access before the worker claims it.

    update jsimplelist.list_members m
    set removed_at = clock_timestamp()
    where m.list_id = shared_list_id
      and m.user_id = member_id;


    if exists (
        select 1
        from jsimplelist.claim_notification_delivery()
    ) then
        raise exception 'Obsolete notification was claimed';
    end if;


    if exists (
        select 1
        from jsimplelist.push_outbox o
        where o.list_id = shared_list_id
          and o.event_type = 'list_updated'
          and o.sent_at is null
          and o.cancelled_at is null
    ) then
        raise exception 'Obsolete notification remains pending';
    end if;

    raise notice 'PASS: obsolete notification cancellation';


    -- Verify retry exhaustion.

    update jsimplelist.list_members m
    set removed_at = null
    where m.list_id = shared_list_id
      and m.user_id = member_id;


    update jsimplelist_private.list_notification_requests r
    set created_at =
        clock_timestamp() - interval '2 minutes'
    where r.list_id = shared_list_id;


    perform jsimplelist.notify_list_members(
        auth.uid(), shared_list_id,
        gen_random_uuid()
    );


    update jsimplelist.push_outbox o
    set attempt_count = 5
    where o.list_id = shared_list_id
      and o.sent_at is null
      and o.cancelled_at is null;


    if exists (
        select 1
        from jsimplelist.claim_notification_delivery()
    ) then
        raise exception 'Exhausted notification reclaimed';
    end if;


    if exists (
        select 1
        from jsimplelist.push_outbox o
        where o.list_id = shared_list_id
          and o.sent_at is null
          and o.cancelled_at is null
    ) then
        raise exception 'Exhausted notification remains pending';
    end if;

    raise notice 'PASS: exhausted notification cancellation';


    -- Delivery operations must remain server-only.

    if has_function_privilege(
        'authenticated',
        'jsimplelist.claim_notification_delivery()',
        'EXECUTE'
    ) or has_function_privilege(
        'anon',
        'jsimplelist.claim_notification_delivery()',
        'EXECUTE'
    ) then
        raise exception 'Client can claim notification deliveries';
    end if;


    if has_function_privilege(
        'authenticated',
        'jsimplelist.validate_notification_delivery(uuid,uuid)',
        'EXECUTE'
    ) or has_function_privilege(
        'anon',
        'jsimplelist.validate_notification_delivery(uuid,uuid)',
        'EXECUTE'
    ) then
        raise exception 'Client can validate delivery claims';
    end if;


    if has_function_privilege(
        'authenticated',
        'jsimplelist.finish_notification_delivery(uuid,uuid,text,text,text)',
        'EXECUTE'
    ) or has_function_privilege(
        'anon',
        'jsimplelist.finish_notification_delivery(uuid,uuid,text,text,text)',
        'EXECUTE'
    ) then
        raise exception 'Client can record notification delivery outcomes';
    end if;


    if not has_function_privilege(
        'service_role',
        'jsimplelist.claim_notification_delivery()',
        'EXECUTE'
    ) or not has_function_privilege(
        'service_role',
        'jsimplelist.validate_notification_delivery(uuid,uuid)',
        'EXECUTE'
    ) or not has_function_privilege(
        'service_role',
        'jsimplelist.finish_notification_delivery(uuid,uuid,text,text,text)',
        'EXECUTE'
    ) then
        raise exception 'Server delivery authority unavailable';
    end if;

    raise notice 'PASS: server-only notification delivery authority';

end;
$$;

rollback to savepoint notification_delivery_tests;

release savepoint notification_delivery_tests;
