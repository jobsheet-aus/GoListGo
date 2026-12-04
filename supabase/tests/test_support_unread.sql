-- Verify independent unread correspondence states and access isolation.

create temporary table support_unread_fixture (
    owner_id uuid,
    staff_id uuid,
    second_staff_id uuid,
    stranger_id uuid,
    thread_id uuid
);

insert into support_unread_fixture
select gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid();

insert into auth.users (id, email, email_confirmed_at)
select account_id,
       account_id::text || '@example.invalid',
       now()
from support_unread_fixture f
cross join lateral (
    values
        (f.owner_id),
        (f.staff_id),
        (f.second_staff_id),
        (f.stranger_id)
) accounts(account_id);

insert into jsimplelist_private.support_staff (user_id)
select staff_id from support_unread_fixture
union all
select second_staff_id from support_unread_fixture;

grant select on support_unread_fixture to authenticated;

set local role authenticated;

do $$
declare
    f record;
    unread boolean;
begin
    select * into f from support_unread_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    perform jsimplelist.create_support_thread(
        'Unread correspondence test',
        'Initial user message',
        f.thread_id
    );

    select (entry->>'unread')::boolean
    into unread
    from jsonb_array_elements(
        jsimplelist.get_support_threads(false)
    ) entry
    where entry->>'id' = f.thread_id::text;

    if unread is distinct from false then
        raise exception 'Own message appeared unread';
    end if;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.staff_id)::text,
        true
    );

    select (entry->>'unread')::boolean
    into unread
    from jsonb_array_elements(
        jsimplelist.get_support_threads(true)
    ) entry
    where entry->>'id' = f.thread_id::text;

    if unread is distinct from true then
        raise exception 'New enquiry did not appear unread';
    end if;

    if jsimplelist.get_support_unread_counts()
        is distinct from '{"personal":0,"staff":1}'::jsonb then
        raise exception 'Incorrect administrative unread count';
    end if;

    perform jsimplelist.get_support_messages(
        f.thread_id,
        true
    );

    select (entry->>'unread')::boolean
    into unread
    from jsonb_array_elements(
        jsimplelist.get_support_threads(true)
    ) entry
    where entry->>'id' = f.thread_id::text;

    if unread is distinct from false then
        raise exception 'Opening enquiry did not record reads';
    end if;

    if jsimplelist.get_support_unread_counts()
        is distinct from '{"personal":0,"staff":0}'::jsonb then
        raise exception 'Read enquiry remained in unread counts';
    end if;

    raise notice 'PASS: initial unread state and read acknowledgement';

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.second_staff_id)::text,
        true
    );

    select (entry->>'unread')::boolean
    into unread
    from jsonb_array_elements(
        jsimplelist.get_support_threads(true)
    ) entry
    where entry->>'id' = f.thread_id::text;

    if unread is distinct from true then
        raise exception 'Administrator read state was shared';
    end if;

    perform jsimplelist.get_support_messages(
        f.thread_id,
        true
    );

    if jsimplelist.get_support_unread_counts()
        is distinct from '{"personal":0,"staff":0}'::jsonb then
        raise exception 'Second administrator read count not cleared';
    end if;

    raise notice 'PASS: independent administrator read states';

    perform jsimplelist.send_support_message(
        f.thread_id,
        'First support reply',
        true
    );

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    select (entry->>'unread')::boolean
    into unread
    from jsonb_array_elements(
        jsimplelist.get_support_threads(false)
    ) entry
    where entry->>'id' = f.thread_id::text;

    if unread is distinct from true then
        raise exception 'Support reply did not appear unread';
    end if;

    if jsimplelist.get_support_unread_counts()
        is distinct from '{"personal":1,"staff":0}'::jsonb then
        raise exception 'Incorrect personal unread count';
    end if;

    perform jsimplelist.get_support_messages(
        f.thread_id,
        false
    );

    perform jsimplelist.get_support_messages(
        f.thread_id,
        false
    );

    select (entry->>'unread')::boolean
    into unread
    from jsonb_array_elements(
        jsimplelist.get_support_threads(false)
    ) entry
    where entry->>'id' = f.thread_id::text;

    if unread is distinct from false then
        raise exception 'Support reply remained unread';
    end if;

    if jsimplelist.get_support_unread_counts()
        is distinct from '{"personal":0,"staff":0}'::jsonb then
        raise exception 'Personal unread count not cleared';
    end if;

    raise notice 'PASS: user reply acknowledgement and repeated retrieval';

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.staff_id)::text,
        true
    );

    perform jsimplelist.set_support_thread_closed(
        f.thread_id,
        true
    );

    perform jsimplelist.set_support_thread_closed(
        f.thread_id,
        false
    );

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    select (entry->>'unread')::boolean
    into unread
    from jsonb_array_elements(
        jsimplelist.get_support_threads(false)
    ) entry
    where entry->>'id' = f.thread_id::text;

    if unread is distinct from false then
        raise exception 'Status change generated unread correspondence';
    end if;

    perform jsimplelist.send_support_message(
        f.thread_id,
        'Another user message',
        false
    );

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.staff_id)::text,
        true
    );

    select (entry->>'unread')::boolean
    into unread
    from jsonb_array_elements(
        jsimplelist.get_support_threads(true)
    ) entry
    where entry->>'id' = f.thread_id::text;

    if unread is distinct from true then
        raise exception 'New message did not restore unread state';
    end if;

    raise notice 'PASS: new messages and enquiry status changes';

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.stranger_id)::text,
        true
    );

    begin
        perform jsimplelist.get_support_messages(
            f.thread_id,
            false
        );

        raise exception 'Unauthorised correspondence retrieval'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Enquiry not found or access denied' then
            raise;
        end if;
    end;

    begin
        perform jsimplelist.get_support_messages(
            f.thread_id,
            true
        );

        raise exception 'Unauthorised administrative retrieval'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support administration access required' then
            raise;
        end if;
    end;

    begin
        perform 1
        from jsimplelist_private.support_message_reads;

        raise exception 'Direct read receipt access permitted'
            using errcode = 'XX000';
    exception when insufficient_privilege then
        null;
    end;

    if jsimplelist.get_support_unread_counts()
        is distinct from '{"personal":0,"staff":0}'::jsonb then
        raise exception 'Unrelated account received unread counts';
    end if;

    raise notice 'PASS: unread correspondence access isolation';
    raise notice 'PASS: authoritative support unread counts';
end;
$$;

reset role;


-- Ensure receipts belong only to authorised readers.

do $$
declare
    f record;
begin
    select * into f from support_unread_fixture;

    if exists (
        select 1
        from jsimplelist_private.support_message_reads
        where user_id = f.stranger_id
    ) then
        raise exception 'Unauthorised account acquired read receipts';
    end if;

    if exists (
        select 1
        from jsimplelist_private.support_message_reads r
        join jsimplelist_private.support_messages m
            on m.id = r.message_id
        where m.thread_id = f.thread_id
          and r.user_id = m.sender_id
    ) then
        raise exception 'Sender acquired unnecessary read receipt';
    end if;
end;
$$;


-- Account deletion must remove the associated read receipts.

delete from auth.users
where id = (
    select second_staff_id from support_unread_fixture
);

do $$
begin
    if exists (
        select 1
        from jsimplelist_private.support_message_reads r
        join support_unread_fixture f
            on r.user_id = f.second_staff_id
    ) then
        raise exception 'Deleted administrator retained read receipts';
    end if;
end;
$$;

delete from auth.users
where id = (
    select owner_id from support_unread_fixture
);

do $$
begin
    if exists (
        select 1
        from jsimplelist_private.support_message_reads r
        join support_unread_fixture f
            on r.user_id in (
                f.owner_id,
                f.staff_id,
                f.second_staff_id
            )
    ) then
        raise exception 'Deleted correspondence retained read receipts';
    end if;

    raise notice 'PASS: support read receipt cleanup';
end;
$$;

delete from auth.users
where id in (
    select staff_id from support_unread_fixture
    union all
    select stranger_id from support_unread_fixture
);

drop table support_unread_fixture;

do $$
begin
    raise notice 'PASS: support unread correspondence';
end;
$$;