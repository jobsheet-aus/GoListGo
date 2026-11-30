-- Owner-authorised revocation using existing lifecycle markers.
create function jsimplelist.cancel_list_invitation(target_list_id uuid, target_invitation_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
begin
    if auth.uid() is null then raise exception 'Authentication required' using errcode = '42501'; end if;
    perform 1 from jsimplelist.lists where id = target_list_id
        and owner_id = auth.uid() and deleted_at is null for update;
    if not found or not jsimplelist_private.is_list_owner(target_list_id) then
        raise exception 'List not found or access denied' using errcode = '42501';
    end if;
    update jsimplelist.list_invitations set cancelled_at = now()
    where id = target_invitation_id and list_id = target_list_id
        and accepted_at is null and cancelled_at is null;
    if not found then
        -- A retry of a cancelled invitation is harmless; acceptance is not cancellation.
        if not exists (select 1 from jsimplelist.list_invitations
            where id = target_invitation_id and list_id = target_list_id
                and cancelled_at is not null and accepted_at is null) then
            raise exception 'Invitation no longer pending';
        end if;
    end if;
end;
$$;
revoke all on function jsimplelist.cancel_list_invitation(uuid, uuid) from public, anon, authenticated;
grant execute on function jsimplelist.cancel_list_invitation(uuid, uuid) to authenticated;

create function jsimplelist.remove_list_member(target_list_id uuid, target_user_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare member_email text;
begin
    if auth.uid() is null then raise exception 'Authentication required' using errcode = '42501'; end if;
    perform 1 from jsimplelist.lists where id = target_list_id
        and owner_id = auth.uid() and deleted_at is null for update;
    if not found or not jsimplelist_private.is_list_owner(target_list_id) then
        raise exception 'List not found or access denied' using errcode = '42501';
    end if;
    if target_user_id is null or target_user_id = auth.uid() then
        raise exception 'Cannot remove list owner' using errcode = '42501';
    end if;
    if not exists (select 1 from jsimplelist.list_members where list_id = target_list_id
        and user_id = target_user_id and role = 'member') then
        raise exception 'Member not found';
    end if;
    select email into member_email from auth.users where id = target_user_id;
    -- Cancel any outstanding invitation first, matching acceptance's lock order.
    update jsimplelist.list_invitations set cancelled_at = now()
        where list_id = target_list_id and lower(trim(invited_email)) = lower(trim(member_email))
        and accepted_at is null and cancelled_at is null;
    update jsimplelist.list_members set removed_at = now()
        where list_id = target_list_id and user_id = target_user_id
        and role = 'member' and removed_at is null;
end;
$$;
revoke all on function jsimplelist.remove_list_member(uuid, uuid) from public, anon, authenticated;
grant execute on function jsimplelist.remove_list_member(uuid, uuid) to authenticated;
