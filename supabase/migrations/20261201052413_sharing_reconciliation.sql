-- Extend existing private account notifications to sharing changes.
-- Broadcast invalidation signals only, never sharing data.

create function jsimplelist_private.broadcast_invitation_access_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    invitation_list_id uuid;
    recipient_email text;
    recipient uuid;
    list_owner uuid;
begin
    if tg_op = 'DELETE' then
        invitation_list_id := old.list_id;
        recipient_email := old.invited_email;
    else
        invitation_list_id := new.list_id;
        recipient_email := new.invited_email;
    end if;

    select owner_id into list_owner
    from jsimplelist.lists
    where id = invitation_list_id;

    if list_owner is not null then
        perform jsimplelist_private.notify_account_access_change(list_owner);
    end if;

    -- Delivery bookkeeping does not change recipient access.
    if tg_op = 'UPDATE' then
        if old.accepted_at is not distinct from new.accepted_at
            and old.cancelled_at is not distinct from new.cancelled_at
            and old.expires_at is not distinct from new.expires_at
            and old.invited_email is not distinct from new.invited_email
            and old.list_id is not distinct from new.list_id
        then
            return null;
        end if;
    end if;

    for recipient in
        select id
        from auth.users
        where email_confirmed_at is not null
          and lower(trim(email)) = lower(trim(recipient_email))
          and id is distinct from list_owner
    loop
        perform jsimplelist_private.notify_account_access_change(recipient);
    end loop;

    return null;
end;
$$;

revoke all
on function jsimplelist_private.broadcast_invitation_access_change()
from public, anon, authenticated;

create trigger broadcast_invitation_access_change
after insert or update or delete
on jsimplelist.list_invitations
for each row
execute function jsimplelist_private.broadcast_invitation_access_change();


-- Preserve existing membership notifications and notify the owner.

create or replace function jsimplelist_private.broadcast_membership_access_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    affected_user uuid;
    affected_list uuid;
    list_owner uuid;
begin
    if tg_op = 'DELETE' then
        if old.removed_at is not null then
            return null;
        end if;

        affected_user := old.user_id;
        affected_list := old.list_id;

    elsif tg_op = 'INSERT' then
        if new.removed_at is not null then
            return null;
        end if;

        affected_user := new.user_id;
        affected_list := new.list_id;

    else
        if (old.removed_at is null) is not distinct from
           (new.removed_at is null) then
            return null;
        end if;

        affected_user := new.user_id;
        affected_list := new.list_id;
    end if;

    perform jsimplelist_private.notify_account_access_change(affected_user);

    select owner_id into list_owner
    from jsimplelist.lists
    where id = affected_list;

    if list_owner is not null
        and list_owner is distinct from affected_user
    then
        perform jsimplelist_private.notify_account_access_change(list_owner);
    end if;

    return null;
end;
$$;


-- Include outstanding invitation recipients when list access changes.

create or replace function jsimplelist_private.broadcast_list_access_change()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    recipient uuid;
begin
    if (old.deleted_at is null) is distinct from
       (new.deleted_at is null) then

        for recipient in
            select member.user_id
            from jsimplelist.list_members as member
            where member.list_id = new.id
              and member.removed_at is null

            union

            select account.id
            from jsimplelist.list_invitations as invitation
            join auth.users as account
              on lower(trim(account.email)) =
                 lower(trim(invitation.invited_email))
            where invitation.list_id = new.id
              and invitation.accepted_at is null
              and invitation.cancelled_at is null
              and invitation.expires_at > now()
              and account.email_confirmed_at is not null
        loop
            perform jsimplelist_private.notify_account_access_change(recipient);
        end loop;
    end if;

    return null;
end;
$$;