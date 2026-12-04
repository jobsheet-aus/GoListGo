-- Verify support identity, isolation, authority and lifecycle.

create temporary table support_fixture (
    owner_id uuid not null,
    stranger_id uuid not null,
    staff_id uuid not null,
    unverified_id uuid not null
);

insert into support_fixture
select gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid();

insert into auth.users (id, email, email_confirmed_at)
select owner_id, owner_id::text || '@example.invalid', now()
from support_fixture
union all
select stranger_id, stranger_id::text || '@example.invalid', now()
from support_fixture
union all
select staff_id, staff_id::text || '@example.invalid', now()
from support_fixture
union all
select unverified_id, unverified_id::text || '@example.invalid', null
from support_fixture;

insert into jsimplelist_private.support_staff (user_id)
select staff_id from support_fixture;

grant select on support_fixture to authenticated, anon;

create temporary table support_test_thread (
    id uuid primary key
);

grant select, insert on support_test_thread to authenticated;


-- Anonymous callers must not access the support API.

set local role anon;

do $$
begin
    begin
        perform jsimplelist.get_support_access();
        raise exception 'Anonymous support access allowed'
            using errcode = 'XX000';
    exception when insufficient_privilege then
        null;
    end;
end;
$$;

reset role;


-- Unverified accounts must not submit enquiries.

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from support_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.unverified_id)::text,
        true
    );

    begin
        perform jsimplelist.create_support_thread(
            'Unverified', 'Must fail'
        );
        raise exception 'Unverified account submitted enquiry'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Verified email address required' then
            raise;
        end if;
    end;
end;
$$;


-- Verified users may create and read their own enquiries.

do $$
declare
    f record;
    test_thread_id uuid;
    messages jsonb;
begin
    select * into f from support_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    if (jsimplelist.get_support_access()->>'is_staff')::boolean then
        raise exception 'Ordinary account granted staff access';
    end if;

    test_thread_id := jsimplelist.create_support_thread(
        'Test enquiry', 'Initial message'
    );

    insert into support_test_thread values (test_thread_id);

    messages := jsimplelist.get_support_messages(test_thread_id);

    if jsonb_array_length(messages) <> 1
       or messages->0->>'body' <> 'Initial message'
       or (messages->0->>'from_support')::boolean then
        raise exception 'Initial correspondence incorrect';
    end if;

    if jsonb_array_length(jsimplelist.get_support_threads()) <> 1 then
        raise exception 'Own enquiry missing';
    end if;

    begin
        perform jsimplelist.create_support_thread(
            repeat('x', 101), 'Invalid subject'
        );
        raise exception 'Oversized subject accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Subject must contain 1 to 100 characters' then
            raise;
        end if;
    end;

    begin
        perform jsimplelist.send_support_message(
            test_thread_id, repeat('x', 3001)
        );
        raise exception 'Oversized message accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Message must contain 1 to 3000 characters' then
            raise;
        end if;
    end;

    begin
        perform jsimplelist.send_support_message(
            test_thread_id, 'Impersonating support', true
        );
        raise exception 'Support impersonation allowed'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support administration access required' then
            raise;
        end if;
    end;
end;
$$;


-- Other accounts cannot read or modify someone else's enquiry.

do $$
declare
    f record;
    test_thread_id uuid;
begin
    select * into f from support_fixture;
    select id into test_thread_id from support_test_thread;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.stranger_id)::text,
        true
    );

    if jsonb_array_length(jsimplelist.get_support_threads()) <> 0 then
        raise exception 'Cross-account enquiry disclosure';
    end if;

    begin
        perform jsimplelist.get_support_messages(test_thread_id);
        raise exception 'Cross-account message disclosure'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Enquiry not found or access denied' then
            raise;
        end if;
    end;

    begin
        perform jsimplelist.send_support_message(
            test_thread_id, 'Unauthorised reply'
        );
        raise exception 'Cross-account reply allowed'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Enquiry not found or access denied' then
            raise;
        end if;
    end;

    begin
        perform jsimplelist.get_support_threads(true);
        raise exception 'Administrative inbox disclosed'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support administration access required' then
            raise;
        end if;
    end;

    begin
        insert into jsimplelist_private.support_staff (user_id)
        values (f.stranger_id);

        raise exception 'Self-promotion allowed'
            using errcode = 'XX000';
    exception when insufficient_privilege then
        null;
    end;
end;
$$;


-- Authorised support administrators can reply and manage enquiries.

do $$
declare
    f record;
    test_thread_id uuid;
begin
    select * into f from support_fixture;
    select id into test_thread_id from support_test_thread;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.staff_id)::text,
        true
    );

    if not (jsimplelist.get_support_access()->>'is_staff')::boolean then
        raise exception 'Staff privileges missing';
    end if;

    if not exists (
        select 1
        from jsonb_array_elements(
            jsimplelist.get_support_threads(true)
        ) as entry
        where entry->>'id' = test_thread_id::text
    ) then
        raise exception 'Enquiry missing from administrative inbox';
    end if;

    perform jsimplelist.send_support_message(
        test_thread_id, 'Support reply', true
    );

    perform jsimplelist.set_support_thread_closed(
        test_thread_id, true
    );

    begin
        perform jsimplelist.send_support_message(
            test_thread_id, 'Reply to closed enquiry', true
        );
        raise exception 'Closed enquiry accepted a reply'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'This enquiry is closed' then
            raise;
        end if;
    end;

    perform jsimplelist.set_support_thread_closed(
        test_thread_id, false
    );

    perform jsimplelist.set_support_restriction(
        f.owner_id, true
    );

    begin
        perform jsimplelist.set_support_restriction(
            f.staff_id, true
        );
        raise exception 'Administrator restriction allowed'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support administrators cannot be restricted' then
            raise;
        end if;
    end;

    begin
        delete from jsimplelist_private.support_staff
        where user_id = f.staff_id;

        raise exception 'Staff privilege management allowed'
            using errcode = 'XX000';
    exception when insufficient_privilege then
        null;
    end;
end;
$$;


-- Restricted users retain read access but cannot submit messages.

do $$
declare
    f record;
    test_thread_id uuid;
    messages jsonb;
begin
    select * into f from support_fixture;
    select id into test_thread_id from support_test_thread;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    messages := jsimplelist.get_support_messages(test_thread_id);

    if jsonb_array_length(messages) <> 2
       or not (messages->1->>'from_support')::boolean then
        raise exception 'Support reply missing';
    end if;

    if messages->1 ? 'sender_id' then
        raise exception 'Administrator identity disclosed';
    end if;

    begin
        perform jsimplelist.send_support_message(
            test_thread_id, 'Restricted reply'
        );
        raise exception 'Restricted user submitted message'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support submissions are restricted' then
            raise;
        end if;
    end;

    begin
        perform jsimplelist.create_support_thread(
            'Restricted enquiry', 'Must fail'
        );
        raise exception 'Restricted user created enquiry'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support submissions are restricted' then
            raise;
        end if;
    end;
end;
$$;


-- Remove restriction and verify rolling submission limits.

do $$
declare
    f record;
    test_thread_id uuid;
begin
    select * into f from support_fixture;
    select id into test_thread_id from support_test_thread;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.staff_id)::text,
        true
    );

    perform jsimplelist.set_support_restriction(
        f.owner_id, false
    );

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    perform jsimplelist.create_support_thread(
        'Second enquiry', 'Second initial message'
    );

    perform jsimplelist.create_support_thread(
        'Third enquiry', 'Third initial message'
    );

    begin
        perform jsimplelist.create_support_thread(
            'Fourth enquiry', 'Must fail'
        );
        raise exception 'New enquiry rate limit bypassed'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Daily new enquiry limit reached' then
            raise;
        end if;
    end;

    for i in 1..17 loop
        perform jsimplelist.send_support_message(
            test_thread_id, 'Reply ' || i
        );
    end loop;

    begin
        perform jsimplelist.send_support_message(
            test_thread_id, 'Excessive reply'
        );
        raise exception 'Message rate limit bypassed'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Daily support message limit reached' then
            raise;
        end if;
    end;
end;
$$;

reset role;


-- Revocation must take effect without a new authentication session.

delete from jsimplelist_private.support_staff
where user_id = (
    select staff_id from support_fixture
);

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from support_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.staff_id)::text,
        true
    );

    if (jsimplelist.get_support_access()->>'is_staff')::boolean then
        raise exception 'Revoked administrator retains privileges';
    end if;

    begin
        perform jsimplelist.get_support_threads(true);
        raise exception 'Revoked administrator retains inbox access'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support administration access required' then
            raise;
        end if;
    end;
end;
$$;

reset role;


-- Account deletion preserves replies from former administrators,
-- but removes correspondence owned by the deleted account.

delete from auth.users
where id = (
    select staff_id from support_fixture
);

do $$
declare
    test_thread_id uuid;
begin
    select id into test_thread_id from support_test_thread;

    if not exists (
        select 1
        from jsimplelist_private.support_messages m
        where m.thread_id = test_thread_id
          and m.from_support
          and m.sender_id is null
          and m.body = 'Support reply'
    ) then
        raise exception 'Former administrator reply lost';
    end if;
end;
$$;

delete from auth.users
where id = (
    select owner_id from support_fixture
);

do $$
declare
    f record;
    test_thread_id uuid;
begin
    select * into f from support_fixture;
    select id into test_thread_id from support_test_thread;

    if exists (
        select 1
        from jsimplelist_private.support_threads
        where owner_id = f.owner_id
    ) then
        raise exception 'Deleted account retains support enquiries';
    end if;

    if exists (
        select 1
        from jsimplelist_private.support_messages m
        where m.thread_id = test_thread_id
    ) then
        raise exception 'Deleted enquiry retains messages';
    end if;

    raise notice 'PASS: support correspondence and administrative authority';
end;
$$;

delete from auth.users
where id in (
    select stranger_id from support_fixture
    union all
    select unverified_id from support_fixture
);

drop table support_test_thread;
drop table support_fixture;