-- Exercise invitation authority using actual database roles.

create temporary table invitation_fixture (
    sender_id uuid,
    recipient_id uuid,
    outsider_id uuid,
    unverified_id uuid,
    list_id uuid,
    other_list_id uuid,
    invitation_id uuid,
    attempted_at timestamptz,
    expires_at timestamptz
);

insert into invitation_fixture
select gen_random_uuid(), gen_random_uuid(),
       gen_random_uuid(), gen_random_uuid(),
       gen_random_uuid(), gen_random_uuid(),
       null, null, null;

insert into auth.users (id, email, email_confirmed_at)
select sender_id, sender_id::text || '@example.invalid', now()
from invitation_fixture
union all
select recipient_id, recipient_id::text || '@example.invalid', now()
from invitation_fixture
union all
select outsider_id, outsider_id::text || '@example.invalid', now()
from invitation_fixture
union all
select unverified_id, unverified_id::text || '@example.invalid', null
from invitation_fixture;

grant select, update on invitation_fixture
to authenticated, service_role;

-- Create two lists belonging to the same sender.

do $$
declare
    f record;
begin
    select * into f from invitation_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', f.sender_id,
            'email', f.sender_id::text || '@example.invalid'
        )::text,
        true
    );

    perform jsimplelist.create_online_list_atomic(
        f.list_id, 'Invitation authority test', 'TODO',
        0, now(), now(), '[]'::jsonb, gen_random_uuid()
    );

    perform jsimplelist.create_online_list_atomic(
        f.other_list_id, 'Second list', 'TODO',
        1, now(), now(), '[]'::jsonb, gen_random_uuid()
    );
end;
$$;

-- Ordinary clients must not invoke server-only delivery functions.

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from invitation_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', f.sender_id,
            'email', f.sender_id::text || '@example.invalid'
        )::text,
        true
    );

    begin
        perform jsimplelist.prepare_list_invitation(
            f.sender_id,
            f.list_id,
            f.recipient_id::text || '@example.invalid'
        );

        raise exception 'Client bypassed server-only sending authority';
    exception
        when insufficient_privilege then null;
    end;

    begin
        insert into jsimplelist.list_invitations (
            list_id, invited_email, invited_by
        )
        values (
            f.list_id,
            f.recipient_id::text || '@example.invalid',
            f.sender_id
        );

        raise exception 'Client inserted an invitation directly';
    exception
        when insufficient_privilege then null;
    end;
end;
$$;

reset role;

-- Exercise the real service-role sending authority.

set local role service_role;

do $$
declare
    f record;
    result jsonb;
begin
    select * into f from invitation_fixture;

    begin
        perform jsimplelist.prepare_list_invitation(
            f.unverified_id,
            f.list_id,
            f.recipient_id::text || '@example.invalid'
        );

        raise exception 'Unverified sender was authorised';
    exception
        when raise_exception then
            if sqlerrm <> 'Verified email address required' then
                raise;
            end if;
    end;

    begin
        perform jsimplelist.prepare_list_invitation(
            f.outsider_id,
            f.list_id,
            f.recipient_id::text || '@example.invalid'
        );

        raise exception 'Non-owner was authorised';
    exception
        when raise_exception then
            if sqlerrm <> 'List not found or access denied' then
                raise;
            end if;
    end;

    result := jsimplelist.prepare_list_invitation(
        f.sender_id,
        f.list_id,
        f.recipient_id::text || '@example.invalid'
    );

    if result->>'sender_email'
       is distinct from f.sender_id::text || '@example.invalid' then
        raise exception 'Incorrect verified sender identity';
    end if;

    if result->>'recipient_email'
       is distinct from f.recipient_id::text || '@example.invalid' then
        raise exception 'Incorrect recipient identity';
    end if;

    update invitation_fixture
    set invitation_id = (result->>'invitation_id')::uuid,
        attempted_at = (result->>'attempted_at')::timestamptz,
        expires_at = (result->>'expires_at')::timestamptz;

    if not jsimplelist.record_invitation_email_sent(
        (result->>'invitation_id')::uuid,
        (result->>'attempted_at')::timestamptz
    ) then
        raise exception 'Could not record email delivery';
    end if;

    begin
        perform jsimplelist.prepare_list_invitation(
            f.sender_id,
            f.other_list_id,
            f.recipient_id::text || '@example.invalid'
        );

        raise exception 'Cross-list cooldown was bypassed';
    exception
        when raise_exception then
            if sqlerrm <>
               'Please wait before inviting this recipient again' then
                raise;
            end if;
    end;
end;
$$;

reset role;

-- Advance the test attempt history without waiting ten minutes.

update jsimplelist_private.invitation_send_attempts
set attempted_at = clock_timestamp() - interval '11 minutes'
where sender_id = (
    select sender_id from invitation_fixture
);

-- Resending must preserve the original invitation and expiry.

set local role service_role;

do $$
declare
    f record;
    result jsonb;
begin
    select * into f from invitation_fixture;

    result := jsimplelist.prepare_list_invitation(
        f.sender_id,
        f.list_id,
        f.recipient_id::text || '@example.invalid',
        f.invitation_id
    );

    if (result->>'invitation_id')::uuid
       is distinct from f.invitation_id then
        raise exception 'Resend created a different invitation';
    end if;

    if (result->>'expires_at')::timestamptz
       is distinct from f.expires_at then
        raise exception 'Resend changed invitation expiry';
    end if;

    if jsimplelist.record_invitation_email_sent(
        f.invitation_id, f.attempted_at
    ) then
        raise exception 'Stale delivery result was accepted';
    end if;
end;
$$;

reset role;

-- The intended recipient may discover and block the sender.

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from invitation_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', f.recipient_id,
            'email', f.recipient_id::text || '@example.invalid'
        )::text,
        true
    );

    if not exists (
        select 1
        from jsimplelist.get_my_pending_invitations() i
        where i.id = f.invitation_id
          and i.inviter_email =
              f.sender_id::text || '@example.invalid'
    ) then
        raise exception 'Pending invitation identity missing';
    end if;

    perform jsimplelist.block_invitation_sender(
        f.invitation_id
    );

    if exists (
        select 1
        from jsimplelist.get_my_pending_invitations() i
        where i.id = f.invitation_id
    ) then
        raise exception 'Blocked invitation remains pending';
    end if;

    if not exists (
        select 1
        from jsimplelist.get_my_invitation_blocks() b
        where b.sender_id = f.sender_id
    ) then
        raise exception 'Sender block was not recorded';
    end if;
end;
$$;

reset role;

-- A block applies across all lists belonging to the sender.

set local role service_role;

do $$
declare
    f record;
begin
    select * into f from invitation_fixture;

    begin
        perform jsimplelist.prepare_list_invitation(
            f.sender_id,
            f.other_list_id,
            f.recipient_id::text || '@example.invalid'
        );

        raise exception 'Blocked sender was authorised';
    exception
        when raise_exception then
            if sqlerrm <> 'Invitation cannot be sent' then
                raise;
            end if;
    end;
end;
$$;

reset role;

-- Unblocking must restore eligibility without erasing rate history.

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from invitation_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', f.recipient_id,
            'email', f.recipient_id::text || '@example.invalid'
        )::text,
        true
    );

    perform jsimplelist.unblock_invitation_sender(f.sender_id);

    if exists (
        select 1
        from jsimplelist.get_my_invitation_blocks() b
        where b.sender_id = f.sender_id
    ) then
        raise exception 'Sender block was not removed';
    end if;
end;
$$;

reset role;

update jsimplelist_private.invitation_send_attempts
set attempted_at = clock_timestamp() - interval '11 minutes'
where sender_id = (
    select sender_id from invitation_fixture
);

set local role service_role;

do $$
declare
    f record;
    result jsonb;
begin
    select * into f from invitation_fixture;

    result := jsimplelist.prepare_list_invitation(
        f.sender_id,
        f.other_list_id,
        f.recipient_id::text || '@example.invalid'
    );

    if result->>'invitation_id' is null then
        raise exception 'Unblocked sender could not invite';
    end if;
end;
$$;

reset role;

-- Three attempts have now been authorised for this recipient.
-- Cancellation and blocking must not have erased that history.

update jsimplelist_private.invitation_send_attempts
set attempted_at = clock_timestamp() - interval '11 minutes'
where sender_id = (
    select sender_id from invitation_fixture
);

set local role service_role;

do $$
declare
    f record;
begin
    select * into f from invitation_fixture;

    begin
        perform jsimplelist.prepare_list_invitation(
            f.sender_id,
            f.list_id,
            f.recipient_id::text || '@example.invalid'
        );

        raise exception 'Recipient daily limit was bypassed';
    exception
        when raise_exception then
            if sqlerrm <> 'Recipient invitation limit reached' then
                raise;
            end if;
    end;
end;
$$;

reset role;

do $$
begin
    raise notice 'PASS: invitation sending authority and blocking';
end;
$$;

do $$
begin
    if to_regprocedure(
        'jsimplelist.replace_list_invitation(uuid,text)'
    ) is not null then
        raise exception 'Legacy invitation creation RPC still exists';
    end if;

    if has_function_privilege(
        'authenticated',
        'jsimplelist_private.create_list_invitation(uuid,uuid,text)',
        'EXECUTE'
    ) then
        raise exception 'Client can invoke private invitation creation';
    end if;

    if has_function_privilege(
        'authenticated',
        'jsimplelist.record_invitation_email_sent(uuid,timestamptz)',
        'EXECUTE'
    ) then
        raise exception 'Client can record email delivery';
    end if;

    if has_function_privilege(
        'anon',
        'jsimplelist.prepare_list_invitation(uuid,uuid,text,uuid)',
        'EXECUTE'
    ) then
        raise exception 'Anonymous invitation preparation allowed';
    end if;

    raise notice 'PASS: legacy invitation authority removed';
end;
$$;

-- Test expiry and unauthorised recipient operations.

update invitation_fixture f
set invitation_id = (
    select i.id
    from jsimplelist.list_invitations i
    where i.list_id = f.other_list_id
      and i.accepted_at is null
      and i.cancelled_at is null
);

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from invitation_fixture;

    if f.invitation_id is null then
        raise exception 'Missing pending invitation fixture';
    end if;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', f.outsider_id,
            'email', f.outsider_id::text || '@example.invalid'
        )::text,
        true
    );

    if exists (
        select 1
        from jsimplelist.get_my_pending_invitations() i
        where i.id = f.invitation_id
    ) then
        raise exception 'Outsider discovered private invitation';
    end if;

    begin
        perform jsimplelist.accept_list_invitation(
            f.invitation_id
        );

        raise exception 'Outsider accepted invitation';
    exception
        when raise_exception then
            if sqlerrm <>
                'Invitation does not belong to authenticated user' then
                raise;
            end if;
    end;

    begin
        perform jsimplelist.decline_list_invitation(
            f.invitation_id
        );

        raise exception 'Outsider declined invitation';
    exception
        when raise_exception then
            if sqlerrm <>
                'Invitation does not belong to authenticated user' then
                raise;
            end if;
    end;
end;
$$;

reset role;

-- Simulate an expired invitation without waiting seven days.

update jsimplelist.list_invitations
set created_at = now() - interval '8 days',
    expires_at = now() - interval '1 day'
where id = (
    select invitation_id from invitation_fixture
);

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from invitation_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', f.recipient_id,
            'email', f.recipient_id::text || '@example.invalid'
        )::text,
        true
    );

    if exists (
        select 1
        from jsimplelist.get_my_pending_invitations() i
        where i.id = f.invitation_id
    ) then
        raise exception 'Expired invitation remains discoverable';
    end if;

    if exists (
        select 1
        from jsimplelist.list_invitations i
        where i.id = f.invitation_id
    ) then
        raise exception 'Recipient RLS exposes expired invitation';
    end if;

    begin
        perform jsimplelist.accept_list_invitation(
            f.invitation_id
        );

        raise exception 'Expired invitation accepted';
    exception
        when raise_exception then
            if sqlerrm <>
                'Invitation not found or no longer active' then
                raise;
            end if;
    end;

    begin
        perform jsimplelist.decline_list_invitation(
            f.invitation_id
        );

        raise exception 'Expired invitation declined';
    exception
        when raise_exception then
            if sqlerrm <>
                'Invitation not found or no longer active' then
                raise;
            end if;
    end;
end;
$$;

reset role;

-- Age existing send attempts outside the rate-limit window
-- so the resend test reaches the actual expiry check.

update jsimplelist_private.invitation_send_attempts
set attempted_at = clock_timestamp() - interval '25 hours'
where sender_id = (
    select sender_id from invitation_fixture
);

set local role service_role;

do $$
declare
    f record;
    result jsonb;
begin
    select * into f from invitation_fixture;

    begin
        perform jsimplelist.prepare_list_invitation(
            f.sender_id,
            f.other_list_id,
            f.recipient_id::text || '@example.invalid',
            f.invitation_id
        );

        raise exception 'Expired invitation resent';
    exception
        when raise_exception then
            if sqlerrm <>
                'Invitation not found or no longer active' then
                raise;
            end if;
    end;

    result := jsimplelist.prepare_list_invitation(
        f.sender_id,
        f.other_list_id,
        f.recipient_id::text || '@example.invalid'
    );

    if (result->>'invitation_id')::uuid = f.invitation_id then
        raise exception 'Expired invitation was reused';
    end if;

    if (result->>'expires_at')::timestamptz <= now() then
        raise exception 'Replacement invitation already expired';
    end if;

    update invitation_fixture
    set invitation_id = (result->>'invitation_id')::uuid;
end;
$$;

reset role;

-- Test successful decline against the current notification constraint.

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from invitation_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', f.recipient_id,
            'email', f.recipient_id::text || '@example.invalid'
        )::text,
        true
    );

    perform jsimplelist.decline_list_invitation(
        f.invitation_id
    );

    if exists (
        select 1
        from jsimplelist.get_my_pending_invitations() i
        where i.id = f.invitation_id
    ) then
        raise exception 'Declined invitation remains pending';
    end if;
end;
$$;

reset role;

do $$
begin
    if not exists (
        select 1
        from jsimplelist.notifications n
        join invitation_fixture f
          on f.invitation_id = n.source_invitation_id
        where n.event_type = 'invitation_declined'
          and n.recipient_user_id = f.sender_id
    ) then
        raise exception 'Decline notification missing';
    end if;

    raise notice 'PASS: invitation expiry and recipient authority';
end;
$$;

-- Exercise the sender-wide limit independently of recipient limits.

delete from jsimplelist_private.invitation_send_attempts
where sender_id = (
    select sender_id from invitation_fixture
);

set local role service_role;

do $$
declare
    f record;
    attempt integer;
begin
    select * into f from invitation_fixture;

    for attempt in 1..20 loop
        perform jsimplelist.prepare_list_invitation(
            f.sender_id,
            f.list_id,
            gen_random_uuid()::text || '@example.invalid'
        );
    end loop;

    begin
        perform jsimplelist.prepare_list_invitation(
            f.sender_id,
            f.other_list_id,
            gen_random_uuid()::text || '@example.invalid'
        );

        raise exception 'Sender daily limit was bypassed';
    exception
        when raise_exception then
            if sqlerrm <> 'Daily invitation limit reached' then
                raise;
            end if;
    end;
end;
$$;

reset role;

do $$
begin
    raise notice 'PASS: sender-wide daily invitation limit';
end;
$$;

-- Verify private records are removed when Auth identities are deleted.
-- Isolated identities avoid disturbing the membership fixtures.

do $$
declare
    deleted_sender uuid := gen_random_uuid();
    deleted_recipient uuid := gen_random_uuid();
    remaining_user uuid := gen_random_uuid();
begin
    insert into auth.users(id,email,email_confirmed_at)
    values
        (deleted_sender,
         deleted_sender::text || '@example.invalid',now()),
        (deleted_recipient,
         deleted_recipient::text || '@example.invalid',now()),
        (remaining_user,
         remaining_user::text || '@example.invalid',now());

    insert into jsimplelist_private.invitation_send_attempts(
        sender_id,recipient_hash,attempted_at
    )
    values (
        deleted_sender,
        pg_catalog.sha256(
            pg_catalog.convert_to(
                remaining_user::text || '@example.invalid',
                'UTF8'
            )
        ),
        now()
    );

    insert into jsimplelist_private.invitation_blocks(
        recipient_id,sender_id
    )
    values
        (remaining_user,deleted_sender),
        (deleted_recipient,remaining_user);

    delete from auth.users
    where id in (deleted_sender,deleted_recipient);

    if exists (
        select 1
        from jsimplelist_private.invitation_send_attempts
        where sender_id = deleted_sender
    ) then
        raise exception 'Deleted sender retains rate history';
    end if;

    if exists (
        select 1
        from jsimplelist_private.invitation_blocks
        where sender_id = deleted_sender
           or recipient_id = deleted_recipient
    ) then
        raise exception 'Deleted account retains invitation blocks';
    end if;

    raise notice 'PASS: private invitation account cleanup';
end;
$$;

drop table invitation_fixture;
