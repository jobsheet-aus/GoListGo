-- Create a private online list and its initial items as one transaction.
-- Existing lists are never updated by this endpoint.
create function jsimplelist.create_online_list_atomic(
    target_list_id uuid,
    target_name text,
    target_kind text,
    target_position integer,
    target_created_at timestamptz,
    target_updated_at timestamptz,
    target_items jsonb,
    target_origin_client_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    current_user_id uuid := auth.uid();
    existing_owner_id uuid;
    existing_deleted_at timestamptz;
    inserted_list_id uuid;
    snapshot jsonb;
begin
    if current_user_id is null then
        raise exception 'Authentication required';
    end if;
    if target_list_id is null or target_position is null
        or target_created_at is null or target_updated_at is null
        or target_origin_client_id is null then
        raise exception 'Missing list metadata';
    end if;
    if target_name is null or length(trim(target_name)) not between 1 and 100 then
        raise exception 'Invalid list name';
    end if;
    if target_kind is null or target_kind not in ('TODO', 'SHOPPING', 'DISCUSSION') then
        raise exception 'Invalid list kind';
    end if;
    if jsonb_typeof(target_items) is distinct from 'array' then
        raise exception 'Items must be an array';
    end if;

    -- The primary key arbitrates concurrent attempts, including legacy callers.
    insert into jsimplelist.lists (id, owner_id, name, kind, created_at, updated_at, deleted_at)
    values (target_list_id, current_user_id, trim(target_name), target_kind,
            target_created_at, target_updated_at, null)
    on conflict (id) do nothing
    returning id into inserted_list_id;

    if inserted_list_id is null then
        select owner_id, deleted_at
        into existing_owner_id, existing_deleted_at
        from jsimplelist.lists where id = target_list_id;
        if not found or existing_owner_id is distinct from current_user_id
            or existing_deleted_at is not null then
            raise exception 'List unavailable';
        end if;
        if not exists (
            select 1 from jsimplelist.list_members
            where list_id = target_list_id and user_id = current_user_id
                and role = 'owner' and removed_at is null
        ) then
            raise exception 'Active ownership required';
        end if;
        snapshot := jsimplelist.get_list_sync_snapshot(target_list_id);
        if snapshot->>'state' is distinct from 'active' then
            raise exception 'List unavailable';
        end if;
        return snapshot || jsonb_build_object('conversion_created', false);
    end if;

    insert into jsimplelist.list_members (list_id, user_id, role, position, joined_at)
    values (target_list_id, current_user_id, 'owner', target_position, now());

    -- Explicit columns prevent callers from choosing ownership, attribution,
    -- tombstone state or a different destination list. No upserts here.
    insert into jsimplelist.items (
        id, list_id, description, quantity, completed, position,
        created_at, updated_at, origin_client_id
    )
    select item.id, target_list_id, item.description, item.quantity,
        item.completed, item.position, item.created_at, item.updated_at,
        target_origin_client_id
    from jsonb_to_recordset(target_items) as item (
        id uuid, description text, quantity integer, completed boolean,
        position integer, created_at timestamptz, updated_at timestamptz
    );

    snapshot := jsimplelist.get_list_sync_snapshot(target_list_id);
    if snapshot->>'state' is distinct from 'active' then
        raise exception 'Could not verify online list';
    end if;
    return snapshot || jsonb_build_object('conversion_created', true);
end;
$$;

revoke all on function jsimplelist.create_online_list_atomic(
    uuid, text, text, integer, timestamptz, timestamptz, jsonb, uuid
) from public, anon, authenticated;

grant execute on function jsimplelist.create_online_list_atomic(
    uuid, text, text, integer, timestamptz, timestamptz, jsonb, uuid
) to authenticated;
