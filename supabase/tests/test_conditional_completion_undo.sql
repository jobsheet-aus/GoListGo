-- Authoritative completion revision and undo regression tests.

create temporary table completion_undo_fixture (
    owner_id uuid,
    member_id uuid,
    list_id uuid,
    item_id uuid,
    client_id uuid
);

insert into completion_undo_fixture
select gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid();

insert into auth.users(id, email)
select owner_id, owner_id::text || '@example.invalid'
from completion_undo_fixture
union all
select member_id, member_id::text || '@example.invalid'
from completion_undo_fixture;

grant select on completion_undo_fixture to authenticated;

set local role authenticated;

do $$
declare
    f record;
    original_id uuid := gen_random_uuid();
    undo_id uuid := gen_random_uuid();
    result jsonb;
    revision_before bigint;
begin
    select * into f from completion_undo_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    perform jsimplelist.create_online_list_atomic(
        f.list_id, 'Conditional undo test',
        'SHOPPING', 10, now(), now(),
        '[]'::jsonb, f.client_id
    );

    perform jsimplelist.apply_online_item_operation(
        gen_random_uuid(),
        f.owner_id, f.list_id, f.item_id,
        'ADD',
        '{"description":"Milk","quantity":2,
          "completed":true,"position":10}',
        f.client_id
    );

    select completion_revision into revision_before
    from jsimplelist.items
    where id = f.item_id;

    perform jsimplelist.apply_online_item_operation(
        original_id,
        f.owner_id, f.list_id, f.item_id,
        'UPDATE', '{"completed":false}',
        f.client_id
    );

    if not exists (
        select 1 from jsimplelist.items
        where id = f.item_id
          and not completed
          and completion_revision = revision_before + 1
    ) then
        raise exception 'Completion revision did not advance';
    end if;

    -- Unrelated changes must not invalidate undo.
    -- Clients must not be able to forge a revision.
    update jsimplelist.items
    set description = 'Full cream milk',
        quantity = 5,
        completion_revision = 999999
    where id = f.item_id;

    if not exists (
        select 1 from jsimplelist.items
        where id = f.item_id
          and completion_revision = revision_before + 1
    ) then
        raise exception 'Unrelated edit changed completion revision';
    end if;

    result := jsimplelist.apply_online_item_operation(
        undo_id,
        f.owner_id, f.list_id, f.item_id,
        'UNDO_COMPLETION',
        jsonb_build_object(
            'original_operation_id', original_id
        ),
        f.client_id
    );

    if result->>'status' is distinct from 'applied'
       or not exists (
           select 1 from jsimplelist.items
           where id = f.item_id
             and completed
             and description = 'Full cream milk'
             and quantity = 5
             and completion_revision = revision_before + 2
       )
    then
        raise exception 'Conditional undo failed';
    end if;

    -- Retrying a committed undo must never repeat it.
    update jsimplelist.items
    set completed = false
    where id = f.item_id;

    result := jsimplelist.apply_online_item_operation(
        undo_id,
        f.owner_id, f.list_id, f.item_id,
        'UNDO_COMPLETION',
        jsonb_build_object(
            'original_operation_id', original_id
        ),
        f.client_id
    );

    if result->>'status'
        is distinct from 'already_applied'
       or not exists (
           select 1 from jsimplelist.items
           where id = f.item_id and not completed
       )
    then
        raise exception 'Undo retry overwrote later change';
    end if;

    raise notice 'PASS: completion revision, safe undo and idempotency';
end;
$$;

reset role;

insert into jsimplelist.list_members (
    list_id, user_id, role, position
)
select list_id, member_id, 'member', 10
from completion_undo_fixture;

set local role authenticated;

do $$
declare
    f record;
    original_id uuid := gen_random_uuid();
    undo_id uuid := gen_random_uuid();
    noop_id uuid := gen_random_uuid();
    result jsonb;
    revision_before bigint;
begin
    select * into f from completion_undo_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    update jsimplelist.items
    set completed = true
    where id = f.item_id;

    perform jsimplelist.apply_online_item_operation(
        original_id,
        f.owner_id, f.list_id, f.item_id,
        'UPDATE', '{"completed":false}',
        f.client_id
    );

    -- An accepted member must not reverse another
    -- account's original operation.
    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.member_id)::text,
        true
    );

    result := jsimplelist.apply_online_item_operation(
        gen_random_uuid(),
        f.member_id, f.list_id, f.item_id,
        'UNDO_COMPLETION',
        jsonb_build_object(
            'original_operation_id', original_id
        ),
        f.client_id
    );

    if result->>'status' is distinct from 'obsolete' then
        raise exception 'Foreign account undo accepted';
    end if;

    -- Another member checks and unchecks the item.
    -- Its final completion value is identical, but the
    -- original completion revision is no longer current.
    update jsimplelist.items
    set completed = true
    where id = f.item_id;

    update jsimplelist.items
    set completed = false
    where id = f.item_id;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    result := jsimplelist.apply_online_item_operation(
        undo_id,
        f.owner_id, f.list_id, f.item_id,
        'UNDO_COMPLETION',
        jsonb_build_object(
            'original_operation_id', original_id
        ),
        f.client_id
    );

    if result->>'status' is distinct from 'obsolete'
       or not exists (
           select 1 from jsimplelist.items
           where id = f.item_id and not completed
       )
    then
        raise exception 'Undo overwrote intervening completion changes';
    end if;

    select completion_revision into revision_before
    from jsimplelist.items
    where id = f.item_id;

    perform jsimplelist.apply_online_item_operation(
        noop_id,
        f.owner_id, f.list_id, f.item_id,
        'UPDATE', '{"completed":false}',
        f.client_id
    );

    if not exists (
        select 1 from jsimplelist.items
        where id = f.item_id
          and completion_revision = revision_before
    ) then
        raise exception 'No-op completion advanced revision';
    end if;

    result := jsimplelist.apply_online_item_operation(
        gen_random_uuid(),
        f.owner_id, f.list_id, f.item_id,
        'UNDO_COMPLETION',
        jsonb_build_object(
            'original_operation_id', noop_id
        ),
        f.client_id
    );

    if result->>'status' is distinct from 'obsolete' then
        raise exception 'No-op completion created undo authority';
    end if;

    raise notice 'PASS: intervening changes, ownership and no-op protection';
end;
$$;

do $$
declare
    f record;
    original_id uuid := gen_random_uuid();
    result jsonb;
begin
    select * into f from completion_undo_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    perform jsimplelist.apply_online_item_operation(
        original_id,
        f.owner_id, f.list_id, f.item_id,
        'UPDATE', '{"completed":true}',
        f.client_id
    );

    perform jsimplelist.apply_online_item_operation(
        gen_random_uuid(),
        f.owner_id, f.list_id, f.item_id,
        'DELETE', '{}', f.client_id
    );

    result := jsimplelist.apply_online_item_operation(
        gen_random_uuid(),
        f.owner_id, f.list_id, f.item_id,
        'UNDO_COMPLETION',
        jsonb_build_object(
            'original_operation_id', original_id
        ),
        f.client_id
    );

    if result->>'status' is distinct from 'obsolete' then
        raise exception 'Deleted item accepted completion undo';
    end if;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', f.owner_id,
            'email', f.owner_id::text || '@example.invalid'
        )::text,
        true
    );

    perform jsimplelist.delete_online_account_data();

    raise notice 'PASS: deletion precedence';
end;
$$;

reset role;

delete from auth.users
where id in (
    select owner_id from completion_undo_fixture
    union all
    select member_id from completion_undo_fixture
);

drop table completion_undo_fixture;
