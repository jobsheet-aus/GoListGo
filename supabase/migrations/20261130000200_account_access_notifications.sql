-- Account-scoped invalidation only: never broadcast list contents or identifiers.
create policy "jsimplelist_receive_account_access_changes"
on realtime.messages for select to authenticated
using (
    extension = 'broadcast'
    and (select auth.uid()) is not null
    and realtime.topic() = 'jsimplelist:account:' || (select auth.uid())::text
);

create function jsimplelist_private.notify_account_access_change(target_user_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
begin
    perform realtime.send('{}'::jsonb, 'access_changed',
        'jsimplelist:account:' || target_user_id::text, true);
end;
$$;
revoke all on function jsimplelist_private.notify_account_access_change(uuid)
from public, anon, authenticated;

create function jsimplelist_private.broadcast_membership_access_change()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if tg_op = 'DELETE' then
        if old.removed_at is null then
            perform jsimplelist_private.notify_account_access_change(old.user_id);
        end if;
    elsif tg_op = 'INSERT' then
        if new.removed_at is null then
            perform jsimplelist_private.notify_account_access_change(new.user_id);
        end if;
    elsif (old.removed_at is null) is distinct from (new.removed_at is null) then
        perform jsimplelist_private.notify_account_access_change(new.user_id);
    end if;
    return null;
end;
$$;
revoke all on function jsimplelist_private.broadcast_membership_access_change()
from public, anon, authenticated;

create trigger broadcast_membership_access_change
 after insert or delete or update of removed_at on jsimplelist.list_members
 for each row execute function jsimplelist_private.broadcast_membership_access_change();

create function jsimplelist_private.broadcast_list_access_change()
returns trigger language plpgsql security definer set search_path = '' as $$
declare recipient uuid;
begin
    if (old.deleted_at is null) is distinct from (new.deleted_at is null) then
        for recipient in select user_id from jsimplelist.list_members
            where list_id = new.id and removed_at is null
        loop
            perform jsimplelist_private.notify_account_access_change(recipient);
        end loop;
    end if;
    return null;
end;
$$;
revoke all on function jsimplelist_private.broadcast_list_access_change()
from public, anon, authenticated;

create trigger broadcast_list_access_change
 after update of deleted_at on jsimplelist.lists
 for each row execute function jsimplelist_private.broadcast_list_access_change();
