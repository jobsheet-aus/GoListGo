-- Verify sharing notifications using the local realtime recording stub.

do $$
declare
    owner_id uuid := gen_random_uuid();
    recipient_id uuid := gen_random_uuid();
    declining_id uuid := gen_random_uuid();
    joining_id uuid := gen_random_uuid();
    pending_id uuid := gen_random_uuid();
    unverified_id uuid := gen_random_uuid();
    unrelated_id uuid := gen_random_uuid();
    target_list uuid := gen_random_uuid();
    invitation_id uuid;

    owner_topic text := 'jsimplelist:account:' || owner_id::text;
    recipient_topic text := 'jsimplelist:account:' || recipient_id::text;
    declining_topic text := 'jsimplelist:account:' || declining_id::text;
    joining_topic text := 'jsimplelist:account:' || joining_id::text;
    pending_topic text := 'jsimplelist:account:' || pending_id::text;
    unverified_topic text := 'jsimplelist:account:' || unverified_id::text;
    unrelated_topic text := 'jsimplelist:account:' || unrelated_id::text;

    owner_before bigint;
    recipient_before bigint;
begin
    insert into auth.users(id, email, email_confirmed_at)
    values
        (owner_id, owner_id::text || '@example.invalid', now()),
        (recipient_id, recipient_id::text || '@example.invalid', now()),
        (declining_id, declining_id::text || '@example.invalid', now()),
        (joining_id, joining_id::text || '@example.invalid', now()),
        (pending_id, pending_id::text || '@example.invalid', now()),
        (unverified_id, unverified_id::text || '@example.invalid', null),
        (unrelated_id, unrelated_id::text || '@example.invalid', now());

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', owner_id,
            'email', owner_id::text || '@example.invalid'
        )::text,
        true
    );

    perform jsimplelist.create_online_list_atomic(
        target_list,
        'Sharing notifications',
        'TODO',
        0,
        now(),
        now(),
        '[]'::jsonb,
        gen_random_uuid()
    );

    -- Invitation creation must notify both parties.

    select count(*) into owner_before
    from realtime.messages
    where topic = owner_topic and event = 'access_changed';

    select count(*) into recipient_before
    from realtime.messages
    where topic = recipient_topic and event = 'access_changed';

    invitation_id := jsimplelist.test_create_invitation(
        target_list,
        recipient_id::text || '@example.invalid'
    );

    if (select count(*) from realtime.messages
        where topic = owner_topic and event = 'access_changed')
        <= owner_before then
        raise exception 'Invitation creation did not notify owner';
    end if;

    if (select count(*) from realtime.messages
        where topic = recipient_topic and event = 'access_changed')
        <= recipient_before then
        raise exception 'Invitation creation did not notify recipient';
    end if;

    -- Delivery bookkeeping must notify only the owner.

    select count(*) into owner_before
    from realtime.messages
    where topic = owner_topic and event = 'access_changed';

    select count(*) into recipient_before
    from realtime.messages
    where topic = recipient_topic and event = 'access_changed';

    update jsimplelist.list_invitations
    set email_attempted_at = clock_timestamp()
    where id = invitation_id;

    if not found then
        raise exception 'Delivery bookkeeping fixture not found';
    end if;

    if (select count(*) from realtime.messages
        where topic = owner_topic and event = 'access_changed')
        <= owner_before then
        raise exception 'Delivery bookkeeping did not notify owner';
    end if;

    if (select count(*) from realtime.messages
        where topic = recipient_topic and event = 'access_changed')
        <> recipient_before then
        raise exception 'Delivery bookkeeping unnecessarily notified recipient';
    end if;

    -- Cancellation must notify both parties.

    select count(*) into owner_before
    from realtime.messages
    where topic = owner_topic and event = 'access_changed';

    perform jsimplelist.cancel_list_invitation(
        target_list,
        invitation_id
    );

    if (select count(*) from realtime.messages
        where topic = owner_topic and event = 'access_changed')
        <= owner_before then
        raise exception 'Cancellation did not notify owner';
    end if;

    if (select count(*) from realtime.messages
        where topic = recipient_topic and event = 'access_changed')
        <= recipient_before then
        raise exception 'Cancellation did not notify recipient';
    end if;

    -- Cancellation retries must not generate further notifications.

    select count(*) into owner_before
    from realtime.messages
    where topic = owner_topic and event = 'access_changed';

    select count(*) into recipient_before
    from realtime.messages
    where topic = recipient_topic and event = 'access_changed';

    perform jsimplelist.cancel_list_invitation(
        target_list,
        invitation_id
    );

    if (select count(*) from realtime.messages
        where topic = owner_topic and event = 'access_changed')
        <> owner_before
        or
        (select count(*) from realtime.messages
        where topic = recipient_topic and event = 'access_changed')
        <> recipient_before then
        raise exception 'Cancellation retry generated unnecessary notifications';
    end if;

    -- Declining an invitation must notify both parties.

    invitation_id := jsimplelist.test_create_invitation(
        target_list,
        declining_id::text || '@example.invalid'
    );

    select count(*) into owner_before
    from realtime.messages
    where topic = owner_topic and event = 'access_changed';

    select count(*) into recipient_before
    from realtime.messages
    where topic = declining_topic and event = 'access_changed';

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', declining_id,
            'email', declining_id::text || '@example.invalid'
        )::text,
        true
    );

    perform jsimplelist.decline_list_invitation(invitation_id);

    if (select count(*) from realtime.messages
        where topic = owner_topic and event = 'access_changed')
        <= owner_before then
        raise exception 'Decline did not notify owner';
    end if;

    if (select count(*) from realtime.messages
        where topic = declining_topic and event = 'access_changed')
        <= recipient_before then
        raise exception 'Decline did not notify recipient';
    end if;

    -- Acceptance must notify both the owner and joining member.

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', owner_id,
            'email', owner_id::text || '@example.invalid'
        )::text,
        true
    );

    invitation_id := jsimplelist.test_create_invitation(
        target_list,
        joining_id::text || '@example.invalid'
    );

    select count(*) into owner_before
    from realtime.messages
    where topic = owner_topic and event = 'access_changed';

    select count(*) into recipient_before
    from realtime.messages
    where topic = joining_topic and event = 'access_changed';

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', joining_id,
            'email', joining_id::text || '@example.invalid'
        )::text,
        true
    );

    perform jsimplelist.accept_list_invitation(invitation_id);

    if (select count(*) from realtime.messages
        where topic = owner_topic and event = 'access_changed')
        <= owner_before then
        raise exception 'Acceptance did not notify owner';
    end if;

    if (select count(*) from realtime.messages
        where topic = joining_topic and event = 'access_changed')
        <= recipient_before then
        raise exception 'Acceptance did not notify joining member';
    end if;

    -- Removing a member must notify both parties.

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', owner_id,
            'email', owner_id::text || '@example.invalid'
        )::text,
        true
    );

    select count(*) into owner_before
    from realtime.messages
    where topic = owner_topic and event = 'access_changed';

    select count(*) into recipient_before
    from realtime.messages
    where topic = joining_topic and event = 'access_changed';

    perform jsimplelist.remove_list_member(
        target_list,
        joining_id
    );

    if (select count(*) from realtime.messages
        where topic = owner_topic and event = 'access_changed')
        <= owner_before then
        raise exception 'Member removal did not notify owner';
    end if;

    if (select count(*) from realtime.messages
        where topic = joining_topic and event = 'access_changed')
        <= recipient_before then
        raise exception 'Member removal did not notify removed member';
    end if;

    -- Invitations must not notify unverified accounts.

    perform jsimplelist.test_create_invitation(
        target_list,
        unverified_id::text || '@example.invalid'
    );

    if exists (
        select 1 from realtime.messages
        where topic = unverified_topic
          and event = 'access_changed'
    ) then
        raise exception 'Invitation notified an unverified account';
    end if;

    -- List deletion must invalidate outstanding invitations.

    perform jsimplelist.test_create_invitation(
        target_list,
        pending_id::text || '@example.invalid'
    );

    select count(*) into recipient_before
    from realtime.messages
    where topic = pending_topic and event = 'access_changed';

    perform jsimplelist.delete_online_list(
        target_list,
        gen_random_uuid()
    );

    if (select count(*) from realtime.messages
        where topic = pending_topic and event = 'access_changed')
        <= recipient_before then
        raise exception 'List deletion did not notify pending recipient';
    end if;

    -- Unrelated and unverified accounts must remain unaffected.

    if exists (
        select 1 from realtime.messages
        where topic in (unverified_topic, unrelated_topic)
          and event = 'access_changed'
    ) then
        raise exception 'Sharing changes notified an unrelated or unverified account';
    end if;

    -- Every account notification must remain private and data-free.

    if exists (
        select 1
        from realtime.messages
        where topic in (
            owner_topic,
            recipient_topic,
            declining_topic,
            joining_topic,
            pending_topic
        )
          and event = 'access_changed'
          and (
              payload is distinct from '{}'::jsonb
              or private is distinct from true
          )
    ) then
        raise exception 'Sharing notification exposed data or was not private';
    end if;

    if has_function_privilege(
        'authenticated',
        'jsimplelist_private.broadcast_invitation_access_change()',
        'EXECUTE'
    ) then
        raise exception 'Client can execute private invitation notification function';
    end if;

    raise notice 'PASS: sharing notifications and account isolation';
end;
$$;