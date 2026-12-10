
-- Verify durable notification email fallback.

savepoint notification_email_binding_tests;

do $$
declare
    owner_id uuid := gen_random_uuid();
    member_id uuid := gen_random_uuid();
    shared_list_id uuid := gen_random_uuid();

    original_email text :=
        member_id::text || '@example.invalid';

    changed_email text :=
        'changed-' || member_id::text || '@example.invalid';

    job jsimplelist.push_outbox%rowtype;
    retried_job jsimplelist.push_outbox%rowtype;

    resolved_email text;
    rejected boolean;

begin

    -- Isolate the disposable delivery fixture.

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
    values
        (
            owner_id,
            owner_id::text || '@example.invalid',
            now(),
            now()
        ),
        (
            member_id,
            original_email,
            now(),
            now()
        );


    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', owner_id
        )::text,
        true
    );


    perform jsimplelist.create_online_list_atomic(
        shared_list_id,
        'Email fallback test',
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


    perform jsimplelist.notify_list_members(
        auth.uid(), shared_list_id,
        gen_random_uuid()
    );


    select *
    into job
    from jsimplelist.claim_notification_delivery();

    if not found
       or job.list_id is distinct from shared_list_id
    then
        raise exception 'Email fallback fixture unavailable';
    end if;


    -- Invalid claim tokens must not bind email.

    resolved_email :=
        jsimplelist.prepare_notification_email(
            job.id,
            gen_random_uuid()
        );

    if resolved_email is not null then
        raise exception 'Foreign delivery token accepted';
    end if;

    raise notice 'PASS: email binding claim isolation';


    -- Resolve the current verified recipient address.

    resolved_email :=
        jsimplelist.prepare_notification_email(
            job.id,
            job.claim_token
        );

    if resolved_email is distinct from original_email then
        raise exception 'Verified email address not resolved';
    end if;


    if not exists (
        select 1
        from jsimplelist.push_outbox o
        where o.id = job.id
          and o.delivery_channel = 'email'
          and o.delivery_email = original_email
    ) then
        raise exception 'Email delivery binding not persisted';
    end if;

    raise notice 'PASS: persistent verified email binding';


    -- Preparing the same claim again must retain
    -- the existing address.

    resolved_email :=
        jsimplelist.prepare_notification_email(
            job.id,
            job.claim_token
        );

    if resolved_email is distinct from original_email then
        raise exception 'Repeated email preparation changed binding';
    end if;

    raise notice 'PASS: idempotent email preparation';


    -- Simulate a temporary email provider failure.

    if jsimplelist.finish_notification_delivery(
        job.id,
        job.claim_token,
        'retry',
        null,
        'Temporary email provider failure'
    ) is distinct from true then
        raise exception 'Email retry could not be recorded';
    end if;


    update jsimplelist.push_outbox
    set next_attempt_at =
        clock_timestamp() - interval '1 second'
    where id = job.id;


    select *
    into retried_job
    from jsimplelist.claim_notification_delivery();

    if not found
       or retried_job.id is distinct from job.id
       or retried_job.delivery_channel is distinct from 'email'
       or retried_job.delivery_email is distinct from original_email
       or retried_job.claim_token = job.claim_token
    then
        raise exception 'Email retry lost delivery binding';
    end if;

    raise notice 'PASS: email retries retain channel and address';


    -- A worker cannot switch a previously bound
    -- email notification back to push delivery.

    rejected := false;

    begin
        perform jsimplelist.finish_notification_delivery(
            retried_job.id,
            retried_job.claim_token,
            'sent',
            'push',
            null
        );

    exception when others then

        if sqlerrm <>
            'Notification email delivery binding cannot change'
        then
            raise;
        end if;

        rejected := true;

    end;

    if not rejected then
        raise exception 'Email delivery switched to push';
    end if;

    raise notice 'PASS: delivery channel switching prevented';


    -- Changing the recipient address invalidates
    -- the previously bound email delivery.

    update auth.users
    set email = changed_email
    where id = member_id;


    if jsimplelist.validate_notification_delivery(
        retried_job.id,
        retried_job.claim_token
    ) is distinct from false then
        raise exception 'Changed recipient address remains authorised';
    end if;


    resolved_email :=
        jsimplelist.prepare_notification_email(
            retried_job.id,
            retried_job.claim_token
        );

    if resolved_email is not null then
        raise exception 'Email retry changed recipient address';
    end if;

    raise notice 'PASS: changed email address invalidates delivery';


    -- Cancel the obsolete delivery.

    if jsimplelist.finish_notification_delivery(
        retried_job.id,
        retried_job.claim_token,
        'cancelled',
        null,
        'Recipient email address changed'
    ) is distinct from true then
        raise exception 'Obsolete email delivery not cancelled';
    end if;


    -- A new notification resolves the new address.

    update jsimplelist_private.list_notification_requests r
    set created_at =
        clock_timestamp() - interval '2 minutes'
    where r.list_id = shared_list_id;


    perform jsimplelist.notify_list_members(
        auth.uid(), shared_list_id,
        gen_random_uuid()
    );


    select *
    into job
    from jsimplelist.claim_notification_delivery();

    if not found
       or job.list_id is distinct from shared_list_id
    then
        raise exception 'New email delivery fixture unavailable';
    end if;


    resolved_email :=
        jsimplelist.prepare_notification_email(
            job.id,
            job.claim_token
        );

    if resolved_email is distinct from changed_email then
        raise exception 'New delivery did not resolve current address';
    end if;


    if jsimplelist.finish_notification_delivery(
        job.id,
        job.claim_token,
        'sent',
        'email',
        null
    ) is distinct from true then
        raise exception 'Email delivery completion failed';
    end if;

    raise notice 'PASS: new delivery resolves current verified email';


    -- Verify server-only authority.

    if has_function_privilege(
        'authenticated',
        'jsimplelist.prepare_notification_email(uuid,uuid)',
        'EXECUTE'
    ) or has_function_privilege(
        'anon',
        'jsimplelist.prepare_notification_email(uuid,uuid)',
        'EXECUTE'
    ) then
        raise exception 'Client can prepare notification emails';
    end if;


    if not has_function_privilege(
        'service_role',
        'jsimplelist.prepare_notification_email(uuid,uuid)',
        'EXECUTE'
    ) then
        raise exception 'Server email preparation unavailable';
    end if;

    raise notice 'PASS: server-only email delivery preparation';

end;
$$;

rollback to savepoint notification_email_binding_tests;

release savepoint notification_email_binding_tests;
