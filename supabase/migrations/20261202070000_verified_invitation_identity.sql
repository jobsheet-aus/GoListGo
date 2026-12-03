-- Resolve invitation authority from the current verified Auth identity.
create function jsimplelist_private.verified_email(target_user_id uuid)
returns text
language sql
stable
security definer
set search_path = ''
as $$
    select nullif(lower(trim(u.email)), '')
    from auth.users u
    where u.id = target_user_id
      and u.email_confirmed_at is not null;
$$;

revoke all on function jsimplelist_private.verified_email(uuid)
from public, anon, authenticated, service_role;

create function jsimplelist_private.current_verified_email()
returns text
language sql
stable
security definer
set search_path = ''
as $$
    select jsimplelist_private.verified_email(auth.uid());
$$;

revoke all on function jsimplelist_private.current_verified_email()
from public, anon, authenticated, service_role;
grant execute on function jsimplelist_private.current_verified_email()
to authenticated;

alter policy list_invitations_select_invitee
on jsimplelist.list_invitations
using (
    accepted_at is null
    and cancelled_at is null
    and expires_at > now()
    and lower(trim(invited_email)) =
        (select jsimplelist_private.current_verified_email())
);

create or replace function jsimplelist.accept_list_invitation(
    target_invitation_id uuid
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    invitation_record jsimplelist.list_invitations%rowtype;
    current_user_id uuid;
    current_email text;
    next_position integer;
    accepted_list_name text;
    actor_display_name text;
begin
    current_user_id := auth.uid();
    current_email := jsimplelist_private.current_verified_email();

    if current_user_id is null then
        raise exception 'Authentication required';
    end if;

    if current_email is null or trim(current_email) = '' then
        raise exception 'Verified email address required';
    end if;

    select *
    into invitation_record
    from jsimplelist.list_invitations
    where id = target_invitation_id
      and lower(trim(invited_email)) = current_email
      and accepted_at is null
      and cancelled_at is null
      and expires_at > now()
    for update;

    if not found then
        raise exception 'Invitation not found or no longer active';
    end if;

    select name
    into accepted_list_name
    from jsimplelist.lists
    where id = invitation_record.list_id
      and deleted_at is null;

    if not found then
        raise exception 'List is no longer active';
    end if;

    select display_name
    into actor_display_name
    from jsimplelist.profiles
    where user_id = current_user_id;

    actor_display_name := coalesce(
        nullif(trim(actor_display_name), ''),
        left(split_part(current_email, '@', 1) || '@', 50)
    );

    select coalesce(max(position), -1) + 1
    into next_position
    from jsimplelist.list_members
    where user_id = current_user_id
      and removed_at is null;

    insert into jsimplelist.list_members (
        list_id,
        user_id,
        role,
        position,
        joined_at,
        removed_at,
        last_seen_at
    )
    values (
        invitation_record.list_id,
        current_user_id,
        invitation_record.role,
        next_position,
        now(),
        null,
        null
    )
    on conflict (list_id, user_id)
    do update set
        role = excluded.role,
        position = excluded.position,
        joined_at = excluded.joined_at,
        removed_at = null;

    update jsimplelist.list_invitations
    set accepted_at = now()
    where id = target_invitation_id;

    /*
     * Membership acceptance is authoritative and must not depend on
     * notification delivery succeeding. Keep notification fan-out in a
     * subtransaction so a notification/outbox failure rolls back only this
     * block while the accepted membership can still commit.
     */
    begin
        insert into jsimplelist.notifications (
            recipient_user_id,
            event_type,
            list_id,
            actor_user_id,
            source_invitation_id,
            list_name,
            actor_display_name
        )
        select
            membership.user_id,
            'invitation_accepted',
            invitation_record.list_id,
            current_user_id,
            invitation_record.id,
            accepted_list_name,
            actor_display_name
        from jsimplelist.list_members as membership
        where membership.list_id = invitation_record.list_id
          and membership.removed_at is null
          and membership.user_id <> current_user_id
        on conflict (
            source_invitation_id,
            recipient_user_id
        )
        do nothing;
    exception
        when others then
            raise warning
                'Failed to create join notifications for invitation %: %',
                invitation_record.id,
                sqlerrm;
    end;

    return invitation_record.list_id;
end;
$$;

create or replace function jsimplelist.decline_list_invitation(
    target_invitation_id uuid
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    invitation_record jsimplelist.list_invitations%rowtype;
    current_user_id uuid;
    current_email text;
    declined_list_name text;
    actor_display_name text;
begin
    current_user_id := auth.uid();
    current_email := jsimplelist_private.current_verified_email();

    if current_user_id is null then
        raise exception 'Authentication required';
    end if;

    if current_email is null or trim(current_email) = '' then
        raise exception 'Verified email address required';
    end if;

    select *
    into invitation_record
    from jsimplelist.list_invitations
    where id = target_invitation_id
      and lower(trim(invited_email)) = current_email
      and accepted_at is null
      and cancelled_at is null
      and expires_at > now()
    for update;

    if not found then
        raise exception 'Invitation not found or no longer active';
    end if;

    select name
    into declined_list_name
    from jsimplelist.lists
    where id = invitation_record.list_id
      and deleted_at is null;

    if not found then
        /*
         * The list disappeared after the invitation was loaded.
         * Cancel the obsolete invitation and return normally so the cleanup
         * commits instead of being rolled back by an exception.
         */
        update jsimplelist.list_invitations
        set cancelled_at = now()
        where id = invitation_record.id;

        return invitation_record.list_id;
    end if;

    select display_name
    into actor_display_name
    from jsimplelist.profiles
    where user_id = current_user_id;

    actor_display_name := coalesce(
        nullif(trim(actor_display_name), ''),
        left(
            split_part(current_email, '@', 1) || '@',
            50
        )
    );

    update jsimplelist.list_invitations
    set cancelled_at = now()
    where id = invitation_record.id;

    insert into jsimplelist.notifications (
        recipient_user_id,
        event_type,
        list_id,
        actor_user_id,
        source_invitation_id,
        list_name,
        actor_display_name
    )
    values (
        invitation_record.invited_by,
        'invitation_declined',
        invitation_record.list_id,
        current_user_id,
        invitation_record.id,
        declined_list_name,
        actor_display_name
    )
    on conflict (source_invitation_id, recipient_user_id)
    do nothing;

    return invitation_record.list_id;
end;
$$;

create or replace function jsimplelist.get_my_pending_invitations()
returns table (
    id uuid,
    list_id uuid,
    invited_by uuid,
    role text,
    list_name text,
    list_kind text,
    inviter_display_name text,
    inviter_avatar_icon text,
    inviter_avatar_colour text,
    inviter_email text,
    expires_at timestamptz
)
language plpgsql
security definer
set search_path = ''
stable
as $$
declare
    current_email text;
begin
    current_email :=
        jsimplelist_private.current_verified_email();

    if auth.uid() is null then
        raise exception 'Authentication required';
    end if;

    if current_email is null or current_email = '' then
        raise exception 'Verified email address required';
    end if;

    return query
    select
        invitation.id,
        invitation.list_id,
        invitation.invited_by,
        invitation.role,
        list_record.name,
        list_record.kind,
        coalesce(
            nullif(trim(profile.display_name), ''),
            case
                when inviter_auth.email is not null
                     and trim(inviter_auth.email) <> ''
                then left(
                    split_part(
                        trim(inviter_auth.email),
                        '@',
                        1
                    ) || '@',
                    50
                )
                else 'GoListGo user'
            end
        ) as inviter_display_name,
        coalesce(
            nullif(trim(profile.avatar_icon), ''),
            'person'
        ) as inviter_avatar_icon,
        coalesce(
            nullif(trim(profile.avatar_colour), ''),
            'blue'
        ) as inviter_avatar_colour,
        inviter_auth.email::text,
        invitation.expires_at
    from jsimplelist.list_invitations as invitation
    join jsimplelist.lists as list_record
      on list_record.id = invitation.list_id
     and list_record.deleted_at is null
    left join jsimplelist.profiles as profile
      on profile.user_id = invitation.invited_by
    left join auth.users as inviter_auth
      on inviter_auth.id = invitation.invited_by
    where invitation.accepted_at is null
      and invitation.cancelled_at is null
      and invitation.expires_at > now()
      and lower(trim(invitation.invited_email)) = current_email
    order by invitation.created_at asc;
end;
$$;

create or replace function jsimplelist_private.create_list_invitation(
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

    if jsimplelist_private.verified_email(current_user_id) is null then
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

create or replace function jsimplelist.prepare_list_invitation(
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

    select jsimplelist_private.verified_email(u.id),
           coalesce(nullif(trim(p.display_name), ''), u.email)
    into sender_email, sender_name
    from auth.users u
    left join jsimplelist.profiles p on p.user_id = u.id
    where u.id = p_sender_id;

    if sender_email is null then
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

create or replace function jsimplelist.block_invitation_sender(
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
    recipient_email := jsimplelist_private.current_verified_email();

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
