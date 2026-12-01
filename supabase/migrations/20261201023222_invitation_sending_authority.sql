-- Server-controlled invitation creation and email authorisation.

create table jsimplelist_private.invitation_send_attempts (
    id uuid primary key default gen_random_uuid(),
    sender_id uuid not null references auth.users(id) on delete cascade,
    recipient_hash bytea not null,
    attempted_at timestamptz not null
);

create index invitation_send_attempts_sender_time_idx
on jsimplelist_private.invitation_send_attempts
    (sender_id, attempted_at);

create index invitation_send_attempts_expiry_idx
on jsimplelist_private.invitation_send_attempts
    (attempted_at);

create table jsimplelist_private.invitation_blocks (
    recipient_id uuid not null references auth.users(id) on delete cascade,
    sender_id uuid not null references auth.users(id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (recipient_id, sender_id),
    check (recipient_id <> sender_id)
);

alter table jsimplelist_private.invitation_send_attempts
enable row level security;

alter table jsimplelist_private.invitation_blocks
enable row level security;

revoke all
on table jsimplelist_private.invitation_send_attempts,
         jsimplelist_private.invitation_blocks
from public, anon, authenticated, service_role;

create function jsimplelist_private.create_list_invitation(
    actor_user_id uuid,
    target_list_id uuid,
    target_email text
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    current_user_id uuid;
    cleaned_email text;
    invited_user_id uuid;
    new_invitation_id uuid;
begin
    current_user_id := actor_user_id;
    cleaned_email := lower(trim(target_email));

    if current_user_id is null then
        raise exception 'Authentication required';
    end if;

    if not exists (
        select 1
        from auth.users
        where id = current_user_id
          and email_confirmed_at is not null
          and nullif(trim(email), '') is not null
    ) then
        raise exception 'Verified email address required';
    end if;

    if target_list_id is null then
        raise exception 'List ID required';
    end if;

    if cleaned_email is null or cleaned_email = '' then
        raise exception 'Email address required';
    end if;

    /* Serialize invitation attempts for this list. */
    perform 1
    from jsimplelist.lists
    where id = target_list_id
      and owner_id = current_user_id
      and deleted_at is null
    for update;

    if not found then
        raise exception 'List not found or access denied';
    end if;

    select id
    into invited_user_id
    from auth.users
    where lower(trim(email)) = cleaned_email
    order by created_at asc
    limit 1;

    if invited_user_id is not null
       and exists (
            select 1
            from jsimplelist.list_members
            where list_id = target_list_id
              and user_id = invited_user_id
              and removed_at is null
       ) then
        raise exception 'This person is already a member of the list';
    end if;

    /* Resolve expired invitations before checking uniqueness. */
    update jsimplelist.list_invitations
    set cancelled_at = now()
    where list_id = target_list_id
      and lower(trim(invited_email)) = cleaned_email
      and accepted_at is null
      and cancelled_at is null
      and expires_at <= now();

    /* Do not delete or resend an already pending invitation. */
    if exists (
        select 1
        from jsimplelist.list_invitations
        where list_id = target_list_id
          and lower(trim(invited_email)) = cleaned_email
          and accepted_at is null
          and cancelled_at is null
    ) then
        raise exception 'An invitation is already pending for this email address';
    end if;

    /* Retain the existing replacement policy for non-pending history. */
    delete from jsimplelist.notifications
    where source_invitation_id in (
        select invitation.id
        from jsimplelist.list_invitations as invitation
        where invitation.list_id = target_list_id
          and lower(trim(invitation.invited_email)) = cleaned_email
    );

    delete from jsimplelist.list_invitations
    where list_id = target_list_id
      and lower(trim(invited_email)) = cleaned_email;

    insert into jsimplelist.list_invitations (
        list_id,
        invited_email,
        invited_by,
        role
    )
    values (
        target_list_id,
        cleaned_email,
        current_user_id,
        'member'
    )
    returning id
    into new_invitation_id;

    return new_invitation_id;
end;
$$;

revoke all
on function jsimplelist_private.create_list_invitation(uuid, uuid, text)
from public, anon, authenticated, service_role;

-- Serialize invitation authorisation and blocking per sender.
create function jsimplelist_private.lock_invitation_sender(
    target_sender_id uuid
)
returns void
language sql
set search_path = ''
as $$
    select pg_catalog.pg_advisory_xact_lock(
        pg_catalog.hashtextextended(
            'golistgo:invitation:' || target_sender_id::text,
            0
        )
    );
$$;

revoke all
on function jsimplelist_private.lock_invitation_sender(uuid)
from public, anon, authenticated, service_role;

create function jsimplelist.prepare_list_invitation(
    p_sender_id uuid,
    p_list_id uuid,
    p_email text,
    p_resend_invitation_id uuid default null
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    sender_email text;
    sender_name text;
    recipient_email text;
    target_recipient_hash bytea;
    list_name text;
    invitation_id uuid;
    invitation_expiry timestamptz;
    claimed_at timestamptz;
    daily_attempts bigint;
    recipient_attempts bigint;
    last_recipient_attempt timestamptz;
begin
    if p_sender_id is null or p_list_id is null then
        raise exception 'Sender and list are required';
    end if;

    recipient_email := lower(trim(p_email));

    if recipient_email is null
       or length(recipient_email) > 254
       or recipient_email !~ '^[^[:space:]@]+@[^[:space:]@]+\.[^[:space:]@]+$'
       or recipient_email ~ '[[:cntrl:]]' then
        raise exception 'Valid email address required';
    end if;

    perform jsimplelist_private.lock_invitation_sender(p_sender_id);

    claimed_at := clock_timestamp();

    select lower(trim(u.email)),
           coalesce(nullif(trim(p.display_name), ''), u.email)
    into sender_email, sender_name
    from auth.users u
    left join jsimplelist.profiles p on p.user_id = u.id
    where u.id = p_sender_id
      and u.email_confirmed_at is not null
      and nullif(trim(u.email), '') is not null;

    if not found then
        raise exception 'Verified email address required';
    end if;

    if sender_email = recipient_email then
        raise exception 'Cannot invite your own account';
    end if;

    select l.name
    into list_name
    from jsimplelist.lists l
    where l.id = p_list_id
      and l.owner_id = p_sender_id
      and l.deleted_at is null
    for update;

    if not found then
        raise exception 'List not found or access denied';
    end if;

    if exists (
        select 1
        from jsimplelist_private.invitation_blocks b
        join auth.users u on u.id = b.recipient_id
        where b.sender_id = p_sender_id
          and lower(trim(u.email)) = recipient_email
    ) then
        raise exception 'Invitation cannot be sent';
    end if;

    target_recipient_hash := pg_catalog.sha256(
        pg_catalog.convert_to(recipient_email, 'UTF8')
    );

    -- Opportunistic expiry avoids a separate cleanup scheduler.
    delete from jsimplelist_private.invitation_send_attempts
    where attempted_at <= claimed_at - interval '24 hours';

    select count(*),
           count(*) filter (
               where a.recipient_hash = target_recipient_hash
           ),
           max(a.attempted_at) filter (
               where a.recipient_hash = target_recipient_hash
           )
    into daily_attempts,
         recipient_attempts,
         last_recipient_attempt
    from jsimplelist_private.invitation_send_attempts a
    where a.sender_id = p_sender_id
      and a.attempted_at > claimed_at - interval '24 hours';

    if daily_attempts >= 20 then
        raise exception 'Daily invitation limit reached';
    end if;

    if recipient_attempts >= 3 then
        raise exception 'Recipient invitation limit reached';
    end if;

    if last_recipient_attempt is not null
       and last_recipient_attempt >
           claimed_at - interval '10 minutes' then
        raise exception 'Please wait before inviting this recipient again';
    end if;

    if p_resend_invitation_id is null then
        invitation_id :=
            jsimplelist_private.create_list_invitation(
                p_sender_id,
                p_list_id,
                recipient_email
            );
    else
        select i.id
        into invitation_id
        from jsimplelist.list_invitations i
        where i.id = p_resend_invitation_id
          and i.list_id = p_list_id
          and i.invited_by = p_sender_id
          and lower(trim(i.invited_email)) = recipient_email
          and i.accepted_at is null
          and i.cancelled_at is null
          and i.expires_at > clock_timestamp()
        for update;

        if not found then
            raise exception 'Invitation not found or no longer active';
        end if;
    end if;

    update jsimplelist.list_invitations i
    set email_attempted_at = claimed_at
    where i.id = invitation_id
    returning i.expires_at into invitation_expiry;

    insert into jsimplelist_private.invitation_send_attempts (
        sender_id,
        recipient_hash,
        attempted_at
    )
    values (
        p_sender_id,
        target_recipient_hash,
        claimed_at
    );

    return jsonb_build_object(
        'invitation_id', invitation_id,
        'list_id', p_list_id,
        'list_name', list_name,
        'recipient_email', recipient_email,
        'sender_email', sender_email,
        'sender_display_name', sender_name,
        'expires_at', invitation_expiry,
        'attempted_at', claimed_at
    );
end;
$$;

revoke all
on function jsimplelist.prepare_list_invitation(uuid, uuid, text, uuid)
from public, anon, authenticated;

grant execute
on function jsimplelist.prepare_list_invitation(uuid, uuid, text, uuid)
to service_role;

create function jsimplelist.record_invitation_email_sent(
    p_invitation_id uuid,
    p_attempted_at timestamptz
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
begin
    update jsimplelist.list_invitations i
    set email_sent_at = clock_timestamp()
    where i.id = p_invitation_id
      and i.email_attempted_at = p_attempted_at;

    return found;
end;
$$;

revoke all
on function jsimplelist.record_invitation_email_sent(uuid, timestamptz)
from public, anon, authenticated;

grant execute
on function jsimplelist.record_invitation_email_sent(uuid, timestamptz)
to service_role;

create function jsimplelist.block_invitation_sender(
    target_invitation_id uuid
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    recipient_id uuid := auth.uid();
    recipient_email text;
    blocked_sender_id uuid;
begin
    select lower(trim(u.email))
    into recipient_email
    from auth.users u
    where u.id = recipient_id
      and u.email_confirmed_at is not null;

    if recipient_email is null then
        raise exception 'Verified email address required';
    end if;

    select i.invited_by
    into blocked_sender_id
    from jsimplelist.list_invitations i
    where i.id = target_invitation_id
      and lower(trim(i.invited_email)) = recipient_email
      and i.invited_by <> recipient_id;

    if not found then
        raise exception 'Invitation not found or access denied';
    end if;

    perform jsimplelist_private.lock_invitation_sender(
        blocked_sender_id
    );

    insert into jsimplelist_private.invitation_blocks (
        recipient_id,
        sender_id
    )
    values (
        recipient_id,
        blocked_sender_id
    )
    on conflict do nothing;

    update jsimplelist.list_invitations i
    set cancelled_at = now()
    where i.invited_by = blocked_sender_id
      and lower(trim(i.invited_email)) = recipient_email
      and i.accepted_at is null
      and i.cancelled_at is null;
end;
$$;

revoke all
on function jsimplelist.block_invitation_sender(uuid)
from public, anon, authenticated;

grant execute
on function jsimplelist.block_invitation_sender(uuid)
to authenticated;

create function jsimplelist.unblock_invitation_sender(
    target_sender_id uuid
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
    if auth.uid() is null then
        raise exception 'Authentication required';
    end if;

    perform jsimplelist_private.lock_invitation_sender(
        target_sender_id
    );

    delete from jsimplelist_private.invitation_blocks b
    where b.recipient_id = auth.uid()
      and b.sender_id = target_sender_id;
end;
$$;

revoke all
on function jsimplelist.unblock_invitation_sender(uuid)
from public, anon, authenticated;

grant execute
on function jsimplelist.unblock_invitation_sender(uuid)
to authenticated;

create function jsimplelist.get_my_invitation_blocks()
returns table (
    sender_id uuid,
    sender_email text,
    sender_display_name text,
    created_at timestamptz
)
language sql
stable
security definer
set search_path = ''
as $$
    select b.sender_id,
           u.email::text,
           coalesce(nullif(trim(p.display_name), ''), u.email)::text,
           b.created_at
    from jsimplelist_private.invitation_blocks b
    join auth.users u on u.id = b.sender_id
    left join jsimplelist.profiles p on p.user_id = b.sender_id
    where b.recipient_id = auth.uid()
    order by b.created_at desc;
$$;

revoke all
on function jsimplelist.get_my_invitation_blocks()
from public, anon, authenticated;

grant execute
on function jsimplelist.get_my_invitation_blocks()
to authenticated;

-- The legacy creation RPC will be retired at delivery cutover.
-- Until then, this migration must remain local.
