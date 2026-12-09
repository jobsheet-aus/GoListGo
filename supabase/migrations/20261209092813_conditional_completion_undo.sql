-- Authoritative completion revisions and conditional undo.
-- Existing browser and legacy mutations remain compatible.

alter table jsimplelist.items
    add column completion_revision bigint not null default 0;

alter table jsimplelist_private.item_operations
    add column item_id uuid,
    add column previous_completed boolean,
    add column completion_revision bigint;

create function jsimplelist_private.maintain_completion_revision()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
    if tg_op = 'INSERT' then
        new.completion_revision := 0;

    elsif new.completed is distinct from old.completed then
        new.completion_revision :=
            old.completion_revision + 1;

    else
        new.completion_revision :=
            old.completion_revision;
    end if;

    return new;
end;
$$;

revoke all on function
    jsimplelist_private.maintain_completion_revision()
    from public, anon, authenticated;

create trigger items_maintain_completion_revision
before insert or update on jsimplelist.items
for each row
execute function
    jsimplelist_private.maintain_completion_revision();

create or replace function jsimplelist.apply_online_item_operation(
    target_operation_id uuid,
    target_account_id uuid,
    target_list_id uuid,
    target_item_id uuid,
    target_kind text,
    target_payload jsonb,
    target_origin_client_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    caller_id uuid := auth.uid();
    request_hash bytea;
    previous_operation
        jsimplelist_private.item_operations%rowtype;
    target_item jsimplelist.items%rowtype;
    item_exists boolean;
    operation_outcome text := 'applied';
    mutation_time timestamptz;
    owner_id uuid;
    original_operation_id uuid;
    original_completion
        jsimplelist_private.item_operations%rowtype;
    recorded_previous_completed boolean;
    recorded_completion_revision bigint;
begin
    if caller_id is null then
        raise exception 'Authentication required';
    end if;

    if target_account_id is distinct from caller_id then
        raise exception 'Operation account mismatch';
    end if;

    if target_operation_id is null
       or target_list_id is null
       or target_item_id is null
       or target_origin_client_id is null
       or target_kind is null
       or target_kind not in (
            'ADD', 'UPDATE', 'DELETE',
            'UNDO_COMPLETION'
        )
       or jsonb_typeof(target_payload) is distinct from 'object'
    then
        raise exception 'Invalid item operation';
    end if;

    -- Lock the list before item rows, consistently with
    -- the existing atomic reorder protocol.
    select l.owner_id
    into owner_id
    from jsimplelist.lists l
    where l.id = target_list_id
      and l.deleted_at is null
    for update;

    if not found then
        raise exception 'List not found or access denied';
    end if;

    if not (
        jsimplelist_private.is_list_owner(target_list_id)
        or jsimplelist_private.is_active_list_member(target_list_id)
    ) then
        raise exception 'List not found or access denied';
    end if;

    -- Prevent membership revocation from passing between
    -- authorisation and mutation.
    if owner_id <> caller_id then
        perform 1
        from jsimplelist.list_members m
        where m.list_id = target_list_id
          and m.user_id = caller_id
          and m.removed_at is null
        for share;

        if not found then
            raise exception 'List not found or access denied';
        end if;
    end if;

    request_hash := pg_catalog.sha256(
        pg_catalog.convert_to(
            jsonb_build_object(
                'account_id', caller_id,
                'list_id', target_list_id,
                'item_id', target_item_id,
                'kind', target_kind,
                'payload', target_payload,
                'origin_client_id', target_origin_client_id
            )::text,
            'UTF8'
        )
    );

    -- Consult the acknowledgement ledger before touching
    -- an item. A previous request may already have committed.
    select *
    into previous_operation
    from jsimplelist_private.item_operations o
    where o.operation_id = target_operation_id;

    if found then
        if previous_operation.account_id <> caller_id
           or previous_operation.list_id <> target_list_id
           or previous_operation.request_hash <> request_hash
        then
            raise exception
                'Operation ID reused with different parameters';
        end if;

        return jsonb_build_object(
            'status',
            case
                when previous_operation.outcome = 'obsolete'
                    then 'obsolete'
                else 'already_applied'
            end
        );
    end if;

    -- Validate the supported fields explicitly.
    if target_kind = 'ADD' then
        if not (
            target_payload ?& array[
                'description', 'quantity',
                'completed', 'position'
            ]
        )
        or target_payload - array[
            'description', 'quantity',
            'completed', 'position'
        ] <> '{}'::jsonb then
            raise exception 'Invalid addition payload';
        end if;

    elsif target_kind = 'UPDATE' then
        if target_payload = '{}'::jsonb
           or target_payload - array[
               'description', 'quantity', 'completed'
           ] <> '{}'::jsonb then
            raise exception 'Invalid modification payload';
        end if;

    elsif target_kind = 'UNDO_COMPLETION' then
        if not (target_payload ? 'original_operation_id')
           or target_payload - 'original_operation_id'
               <> '{}'::jsonb
           or jsonb_typeof(
               target_payload->'original_operation_id'
           ) is distinct from 'string'
        then
            raise exception 'Invalid completion undo payload';
        end if;

        original_operation_id :=
            (target_payload->>'original_operation_id')::uuid;

        select *
        into original_completion
        from jsimplelist_private.item_operations o
        where o.operation_id = original_operation_id
          and o.account_id = caller_id
          and o.list_id = target_list_id
          and o.item_id = target_item_id
          and o.outcome = 'applied'
          and o.previous_completed is not null
          and o.completion_revision is not null;

        if not found then
            operation_outcome := 'obsolete';
        end if;

    elsif target_payload <> '{}'::jsonb then
        raise exception 'Invalid deletion payload';
    end if;

    if target_payload ? 'description' then
        if jsonb_typeof(target_payload->'description')
            is distinct from 'string'
           or length(btrim(target_payload->>'description')) = 0
        then
            raise exception 'Invalid item description';
        end if;
    end if;

    if target_payload ? 'quantity' then
        if jsonb_typeof(target_payload->'quantity')
            not in ('number', 'null')
        then
            raise exception 'Invalid item quantity';
        end if;

        if (target_payload->>'quantity')::integer <= 0 then
            raise exception 'Invalid item quantity';
        end if;
    end if;

    if target_payload ? 'completed'
       and jsonb_typeof(target_payload->'completed')
           is distinct from 'boolean'
    then
        raise exception 'Invalid completion state';
    end if;

    if target_payload ? 'position'
       and jsonb_typeof(target_payload->'position')
           is distinct from 'number'
    then
        raise exception 'Invalid item position';
    end if;

    -- Item identity is always scoped to the authorised list.
    select *
    into target_item
    from jsimplelist.items i
    where i.id = target_item_id
      and i.list_id = target_list_id
    for update;

    item_exists := found;

    mutation_time := clock_timestamp();

    if target_kind = 'ADD' then
        if item_exists then
            raise exception 'Item identifier already exists';
        end if;

        insert into jsimplelist.items (
            id,
            list_id,
            description,
            quantity,
            completed,
            position,
            created_at,
            updated_at,
            origin_client_id
        )
        values (
            target_item_id,
            target_list_id,
            target_payload->>'description',
            (target_payload->>'quantity')::integer,
            (target_payload->>'completed')::boolean,
            (target_payload->>'position')::integer,
            mutation_time,
            mutation_time,
            target_origin_client_id
        );

    elsif not item_exists
          or target_item.deleted_at is not null then

        -- Deletion wins over delayed modifications.
        -- Record the terminal outcome to prevent retries
        -- from ever resurrecting the item.
        operation_outcome := 'obsolete';

    elsif target_kind = 'UNDO_COMPLETION' then
        if operation_outcome = 'obsolete'
           or target_item.completion_revision
               is distinct from
                   original_completion.completion_revision
           or target_item.completed
               is not distinct from
                   original_completion.previous_completed
        then
            operation_outcome := 'obsolete';

        else
            update jsimplelist.items i
            set completed =
                    original_completion.previous_completed,
                updated_at = mutation_time,
                origin_client_id = target_origin_client_id
            where i.id = target_item_id
              and i.list_id = target_list_id
              and i.deleted_at is null;
        end if;

    elsif target_kind = 'UPDATE' then
        if target_payload ? 'completed'
           and target_item.completed is distinct from
               (target_payload->>'completed')::boolean
        then
            recorded_previous_completed :=
                target_item.completed;
        end if;

        update jsimplelist.items i
        set description = case
                when target_payload ? 'description'
                    then target_payload->>'description'
                else i.description
            end,
            quantity = case
                when target_payload ? 'quantity'
                    then (target_payload->>'quantity')::integer
                else i.quantity
            end,
            completed = case
                when target_payload ? 'completed'
                    then (target_payload->>'completed')::boolean
                else i.completed
            end,
            updated_at = mutation_time,
            origin_client_id = target_origin_client_id
        where i.id = target_item_id
          and i.list_id = target_list_id
          and i.deleted_at is null;

    else
        update jsimplelist.items i
        set deleted_at = mutation_time,
            updated_at = mutation_time,
            origin_client_id = target_origin_client_id
        where i.id = target_item_id
          and i.list_id = target_list_id
          and i.deleted_at is null;
    end if;

    if recorded_previous_completed is not null then
        select i.completion_revision
        into strict recorded_completion_revision
        from jsimplelist.items i
        where i.id = target_item_id
          and i.list_id = target_list_id;
    end if;

    -- Mutation and acknowledgement commit together.
    -- A concurrent operation-ID collision rolls back
    -- the entire transaction, including the item write.
    insert into jsimplelist_private.item_operations (
        operation_id,
        account_id,
        list_id,
        request_hash,
        outcome,
        item_id,
        previous_completed,
        completion_revision
    )
    values (
        target_operation_id,
        caller_id,
        target_list_id,
        request_hash,
        operation_outcome,
        target_item_id,
        recorded_previous_completed,
        recorded_completion_revision
    );

    return jsonb_build_object(
        'status', operation_outcome
    );
end;
$$;

revoke all on function jsimplelist.apply_online_item_operation(
    uuid, uuid, uuid, uuid, text, jsonb, uuid
) from public, anon, authenticated;

grant execute on function jsimplelist.apply_online_item_operation(
    uuid, uuid, uuid, uuid, text, jsonb, uuid
) to authenticated;
