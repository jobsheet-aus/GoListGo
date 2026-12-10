/*
 * Bind manual notification intent to its originating
 * account, independently of client session changes.
 */

create function jsimplelist.notify_list_members(
    target_account_id uuid,
    target_list_id uuid,
    target_request_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
begin
    if target_account_id is null
       or auth.uid() is distinct from target_account_id
    then
        raise exception 'Notification account changed';
    end if;

    return jsimplelist.notify_list_members(
        target_list_id,
        target_request_id
    );
end;
$$;

revoke all on function
    jsimplelist.notify_list_members(uuid, uuid, uuid)
from public, anon, authenticated;

grant execute on function
    jsimplelist.notify_list_members(uuid, uuid, uuid)
to authenticated;


-- Clients must explicitly identify the originating account.

revoke all on function
    jsimplelist.notify_list_members(uuid, uuid)
from public, anon, authenticated;
