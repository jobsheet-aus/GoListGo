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

drop table invitation_fixture;
