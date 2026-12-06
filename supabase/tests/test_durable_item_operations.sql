-- Durable item operation regression tests.
-- Synthetic accounts and lists in the disposable test database.

create temporary table item_operation_fixture (
    owner_id uuid,
    member_id uuid,
    stranger_id uuid,
    list_id uuid,
    item_id uuid,
    client_id uuid,
    add_id uuid,
    update_id uuid,
    delete_id uuid
);

insert into item_operation_fixture
select gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid();

insert into auth.users(id, email)
select owner_id, owner_id::text || '@example.invalid'
from item_operation_fixture
union all
select member_id, member_id::text || '@example.invalid'
from item_operation_fixture
union all
select stranger_id, stranger_id::text || '@example.invalid'
from item_operation_fixture;

grant select on item_operation_fixture to authenticated;

set local role authenticated;

do $$
declare
    f record;
    payload jsonb;
    result jsonb;
begin
    select * into f from item_operation_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    perform jsimplelist.create_online_list_atomic(
        f.list_id, 'Durable item test',
        'SHOPPING', 10, now(), now(),
        '[]'::jsonb, f.client_id
    );

    payload := jsonb_build_object(
        'description', 'Milk',
        'quantity', 2,
        'completed', false,
        'position', 10
    );

    result := jsimplelist.apply_online_item_operation(
        f.add_id, f.owner_id, f.list_id, f.item_id,
        'ADD', payload, f.client_id
    );

    if result->>'status' is distinct from 'applied' then
        raise exception 'Addition failed';
    end if;

    result := jsimplelist.apply_online_item_operation(
        f.add_id, f.owner_id, f.list_id, f.item_id,
        'ADD', payload, f.client_id
    );

    if result->>'status'
        is distinct from 'already_applied'
    then
        raise exception 'Addition retry failed';
    end if;

    -- Simulate an independent browser modification.
    update jsimplelist.items
    set description = 'Full cream milk', quantity = 5
    where id = f.item_id;

    perform jsimplelist.apply_online_item_operation(
        f.add_id, f.owner_id, f.list_id, f.item_id,
        'ADD', payload, f.client_id
    );

    if not exists (
        select 1 from jsimplelist.items
        where id = f.item_id
          and description = 'Full cream milk'
          and quantity = 5
    ) then
        raise exception 'Addition retry overwrote later edits';
    end if;

    result := jsimplelist.apply_online_item_operation(
        f.update_id, f.owner_id, f.list_id, f.item_id,
        'UPDATE', '{"completed":true}', f.client_id
    );

    if result->>'status' is distinct from 'applied' then
        raise exception 'Modification failed';
    end if;

    if not exists (
        select 1 from jsimplelist.items
        where id = f.item_id
          and description = 'Full cream milk'
          and quantity = 5
          and completed
    ) then
        raise exception 'Modification overwrote unrelated fields';
    end if;

    -- A later completion change must survive a retry.
    update jsimplelist.items
    set completed = false
    where id = f.item_id;

    result := jsimplelist.apply_online_item_operation(
        f.update_id, f.owner_id, f.list_id, f.item_id,
        'UPDATE', '{"completed":true}', f.client_id
    );

    if result->>'status' is distinct from 'already_applied'
       or not exists (
           select 1 from jsimplelist.items
           where id = f.item_id and not completed
       )
    then
        raise exception 'Modification retry overwrote later changes';
    end if;

    begin
        perform jsimplelist.apply_online_item_operation(
            f.update_id, f.owner_id, f.list_id, f.item_id,
            'UPDATE', '{"quantity":7}', f.client_id
        );

        raise exception 'Changed request accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <>
            'Operation ID reused with different parameters'
        then
            raise;
        end if;
    end;

    perform jsimplelist.apply_online_item_operation(
        gen_random_uuid(), f.owner_id, f.list_id, f.item_id,
        'UPDATE', '{"quantity":null}', f.client_id
    );

    if not exists (
        select 1 from jsimplelist.items
        where id = f.item_id and quantity is null
    ) then
        raise exception 'Explicit quantity clearing failed';
    end if;

    raise notice 'PASS: durable addition and field-specific modification';
end;
$$;

reset role;

insert into jsimplelist.list_members (
    list_id, user_id, role, position
)
select list_id, member_id, 'member', 10
from item_operation_fixture;

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from item_operation_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.member_id)::text,
        true
    );

    begin
        perform jsimplelist.apply_online_item_operation(
            gen_random_uuid(), f.owner_id, f.list_id, f.item_id,
            'UPDATE', '{"quantity":7}', f.client_id
        );

        raise exception 'Foreign initiating account accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Operation account mismatch' then
            raise;
        end if;
    end;

    begin
        perform jsimplelist.apply_online_item_operation(
            f.update_id, f.member_id, f.list_id, f.item_id,
            'UPDATE', '{"completed":true}', f.client_id
        );

        raise exception 'Foreign operation identity accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <>
            'Operation ID reused with different parameters'
        then
            raise;
        end if;
    end;

    if jsimplelist.apply_online_item_operation(
        gen_random_uuid(), f.member_id, f.list_id, f.item_id,
        'UPDATE', '{"quantity":3}', f.client_id
    )->>'status' is distinct from 'applied' then
        raise exception 'Authorised member mutation failed';
    end if;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.stranger_id)::text,
        true
    );

    begin
        perform jsimplelist.apply_online_item_operation(
            gen_random_uuid(),
            f.stranger_id, f.list_id, f.item_id,
            'DELETE', '{}', f.client_id
        );

        raise exception 'Unauthorised deletion accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'List not found or access denied' then
            raise;
        end if;
    end;

    raise notice 'PASS: account and membership isolation';
end;
$$;

do $$
declare
    f record;
    result jsonb;
    obsolete_id uuid := gen_random_uuid();
begin
    select * into f from item_operation_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    result := jsimplelist.apply_online_item_operation(
        f.delete_id, f.owner_id, f.list_id, f.item_id,
        'DELETE', '{}', f.client_id
    );

    if result->>'status' is distinct from 'applied' then
        raise exception 'Deletion failed';
    end if;

    result := jsimplelist.apply_online_item_operation(
        f.delete_id, f.owner_id, f.list_id, f.item_id,
        'DELETE', '{}', f.client_id
    );

    if result->>'status'
        is distinct from 'already_applied'
    then
        raise exception 'Deletion retry failed';
    end if;

    result := jsimplelist.apply_online_item_operation(
        obsolete_id, f.owner_id, f.list_id, f.item_id,
        'UPDATE', '{"description":"Delayed edit"}',
        f.client_id
    );

    if result->>'status' is distinct from 'obsolete' then
        raise exception 'Deleted item modification accepted';
    end if;

    result := jsimplelist.apply_online_item_operation(
        obsolete_id, f.owner_id, f.list_id, f.item_id,
        'UPDATE', '{"description":"Delayed edit"}',
        f.client_id
    );

    if result->>'status' is distinct from 'obsolete' then
        raise exception 'Obsolete operation retry failed';
    end if;

    raise notice 'PASS: deletion and tombstone precedence';
end;
$$;

reset role;

do $$
declare
    f record;
begin
    select * into f from item_operation_fixture;

    if not exists (
        select 1 from jsimplelist.items
        where id = f.item_id
          and deleted_at is not null
          and description = 'Full cream milk'
    ) then
        raise exception 'Tombstone was modified or resurrected';
    end if;

    if has_function_privilege(
        'anon',
        'jsimplelist.apply_online_item_operation(uuid,uuid,uuid,uuid,text,jsonb,uuid)',
        'EXECUTE'
    ) then
        raise exception 'Anonymous mutation execution permitted';
    end if;

    if has_table_privilege(
        'authenticated',
        'jsimplelist_private.item_operations',
        'SELECT'
    ) or has_table_privilege(
        'authenticated',
        'jsimplelist_private.item_operations',
        'INSERT'
    ) then
        raise exception 'Direct acknowledgement ledger access permitted';
    end if;

    raise notice 'PASS: acknowledgement ledger protection';
end;
$$;

-- Exercise the existing account deletion routine and
-- confirm physical list deletion cascades to the ledger.

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from item_operation_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', f.owner_id,
            'email', f.owner_id::text || '@example.invalid'
        )::text,
        true
    );

    perform jsimplelist.delete_online_account_data();
end;
$$;

reset role;

do $$
begin
    if exists (
        select 1
        from jsimplelist_private.item_operations o
        join item_operation_fixture f
          on o.list_id = f.list_id
    ) then
        raise exception 'Deleted list retained acknowledgements';
    end if;

    raise notice 'PASS: deletion acknowledgement cleanup';
end;
$$;

delete from auth.users
where id in (
    select owner_id from item_operation_fixture
    union all
    select member_id from item_operation_fixture
    union all
    select stranger_id from item_operation_fixture
);

drop table item_operation_fixture;
