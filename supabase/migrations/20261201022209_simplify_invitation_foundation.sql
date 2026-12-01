-- Simplified invitation lifecycle foundation.
-- Email delivery and abuse controls follow before production cutover.

alter table jsimplelist.list_invitations
    add column expires_at timestamptz,
    add column email_attempted_at timestamptz,
    add column email_sent_at timestamptz;

update jsimplelist.list_invitations
set expires_at = created_at + interval '7 days';

alter table jsimplelist.list_invitations
    alter column expires_at set not null,
    alter column expires_at set default (now() + interval '7 days');

alter table jsimplelist.list_invitations
    add constraint list_invitations_valid_expiry
    check (expires_at > created_at);

-- All client mutations must use controlled RPCs.
revoke insert, update, delete, truncate
on table jsimplelist.list_invitations
from public, anon, authenticated;

drop policy if exists list_invitations_insert_owner
on jsimplelist.list_invitations;

drop policy if exists list_invitations_update_owner
on jsimplelist.list_invitations;

alter policy list_invitations_select_invitee
on jsimplelist.list_invitations
using (
    accepted_at is null
    and cancelled_at is null
    and expires_at > now()
    and lower(trim(invited_email)) =
        lower(trim(coalesce((select auth.jwt() ->> 'email'), '')))
);


create or replace function jsimplelist.replace_list_invitation(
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
    current_user_id := auth.uid();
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
    current_email := auth.jwt() ->> 'email';

    if current_user_id is null then
        raise exception 'Authentication required';
    end if;

    if current_email is null or trim(current_email) = '' then
        raise exception 'Authenticated email required';
    end if;

    select *
    into invitation_record
    from jsimplelist.list_invitations
    where id = target_invitation_id
      and accepted_at is null
      and cancelled_at is null
      and expires_at > now()
    for update;

    if not found then
        raise exception 'Invitation not found or no longer active';
    end if;

    if lower(invitation_record.invited_email) <> lower(current_email) then
        raise exception 'Invitation does not belong to authenticated user';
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
    current_email := auth.jwt() ->> 'email';

    if current_user_id is null then
        raise exception 'Authentication required';
    end if;

    if current_email is null or trim(current_email) = '' then
        raise exception 'Authenticated email required';
    end if;

    select *
    into invitation_record
    from jsimplelist.list_invitations
    where id = target_invitation_id
      and accepted_at is null
      and cancelled_at is null
      and expires_at > now()
    for update;

    if not found then
        raise exception 'Invitation not found or no longer active';
    end if;

    if lower(trim(invitation_record.invited_email))
       <> lower(trim(current_email)) then
        raise exception 'Invitation does not belong to authenticated user';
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

drop function jsimplelist.get_my_pending_invitations();

create function jsimplelist.get_my_pending_invitations()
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
        lower(trim(auth.jwt() ->> 'email'));

    if auth.uid() is null then
        raise exception 'Authentication required';
    end if;

    if current_email is null or current_email = '' then
        raise exception 'Authenticated email required';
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

revoke all
on function jsimplelist.get_my_pending_invitations()
from public, anon, authenticated;

grant execute
on function jsimplelist.get_my_pending_invitations()
to authenticated;
