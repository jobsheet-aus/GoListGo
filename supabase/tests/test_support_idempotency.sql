-- Verify repeated support submissions and request identity isolation.

create temporary table support_retry_fixture (
    owner_id uuid,
    stranger_id uuid,
    staff_id uuid,
    enquiry_id uuid,
    reply_id uuid
);

insert into support_retry_fixture
select gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid();

insert into auth.users (id, email, email_confirmed_at)
select owner_id, owner_id::text || '@example.invalid', now()
from support_retry_fixture
union all
select stranger_id, stranger_id::text || '@example.invalid', now()
from support_retry_fixture
union all
select staff_id, staff_id::text || '@example.invalid', now()
from support_retry_fixture;

insert into jsimplelist_private.support_staff (user_id)
select staff_id from support_retry_fixture;

grant select on support_retry_fixture to authenticated;

set local role authenticated;

do $$
declare
    f record;
    original_id uuid;
    repeated_id uuid;
begin
    select * into f from support_retry_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    original_id := jsimplelist.create_support_thread(
        'Retry test',
        'Initial message',
        f.enquiry_id
    );

    repeated_id := jsimplelist.create_support_thread(
        'Retry test',
        'Initial message',
        f.enquiry_id
    );

    if original_id is distinct from f.enquiry_id
       or repeated_id is distinct from original_id then
        raise exception 'Enquiry retry returned incorrect identifier';
    end if;

    begin
        perform jsimplelist.create_support_thread(
            'Changed subject',
            'Initial message',
            f.enquiry_id
        );

        raise exception 'Changed enquiry accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support request identifier conflict' then
            raise;
        end if;
    end;

    begin
        perform jsimplelist.create_support_thread(
            'Retry test',
            'Changed message',
            f.enquiry_id
        );

        raise exception 'Changed initial message accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support request identifier conflict' then
            raise;
        end if;
    end;

    original_id := jsimplelist.send_support_message(
        f.enquiry_id,
        'Follow-up message',
        false,
        f.reply_id
    );

    repeated_id := jsimplelist.send_support_message(
        f.enquiry_id,
        'Follow-up message',
        false,
        f.reply_id
    );

    if original_id is distinct from f.reply_id
       or repeated_id is distinct from original_id then
        raise exception 'Reply retry returned incorrect identifier';
    end if;

    begin
        perform jsimplelist.send_support_message(
            f.enquiry_id,
            'Changed follow-up message',
            false,
            f.reply_id
        );

        raise exception 'Changed reply accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support request identifier conflict' then
            raise;
        end if;
    end;

    raise notice 'PASS: repeated correspondence submissions';
end;
$$;


-- Another account cannot reuse an existing request identifier.

do $$
declare
    f record;
begin
    select * into f from support_retry_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.stranger_id)::text,
        true
    );

    begin
        perform jsimplelist.create_support_thread(
            'Retry test',
            'Initial message',
            f.enquiry_id
        );

        raise exception 'Foreign enquiry identifier accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support request identifier conflict' then
            raise;
        end if;
    end;

    begin
        perform jsimplelist.send_support_message(
            f.enquiry_id,
            'Follow-up message',
            false,
            f.reply_id
        );

        raise exception 'Foreign reply identifier accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Support request identifier conflict' then
            raise;
        end if;
    end;

    raise notice 'PASS: support request identity isolation';
end;
$$;


-- Whitespace-only and excessively padded submissions are invalid.

do $$
declare
    f record;
begin
    select * into f from support_retry_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    begin
        perform jsimplelist.create_support_thread(
            E'\t\n\r',
            'Valid message'
        );

        raise exception 'Whitespace-only subject accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Subject must contain 1 to 100 characters' then
            raise;
        end if;
    end;

    begin
        perform jsimplelist.create_support_thread(
            'Valid subject',
            E'\t\n\r'
        );

        raise exception 'Whitespace-only message accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Message must contain 1 to 3000 characters' then
            raise;
        end if;
    end;

    begin
        perform jsimplelist.send_support_message(
            f.enquiry_id,
            repeat(' ', 3000) || 'Message'
        );

        raise exception 'Oversized padded message accepted'
            using errcode = 'XX000';
    exception when raise_exception then
        if sqlerrm <> 'Message must contain 1 to 3000 characters' then
            raise;
        end if;
    end;

    raise notice 'PASS: support whitespace and length validation';
end;
$$;


-- A successful submission may be acknowledged again after
-- the enquiry has been closed or the account restricted.

do $$
declare
    f record;
begin
    select * into f from support_retry_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.staff_id)::text,
        true
    );

    perform jsimplelist.set_support_thread_closed(
        f.enquiry_id,
        true
    );

    perform jsimplelist.set_support_restriction(
        f.owner_id,
        true
    );

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    if jsimplelist.create_support_thread(
        'Retry test',
        'Initial message',
        f.enquiry_id
    ) is distinct from f.enquiry_id then
        raise exception 'Existing enquiry acknowledgement failed';
    end if;

    if jsimplelist.send_support_message(
        f.enquiry_id,
        'Follow-up message',
        false,
        f.reply_id
    ) is distinct from f.reply_id then
        raise exception 'Existing reply acknowledgement failed';
    end if;

    raise notice 'PASS: acknowledgement after closure and restriction';
end;
$$;

reset role;


-- Repeated submissions must not create additional messages
-- or additional notification jobs.

do $$
declare
    f record;
begin
    select * into f from support_retry_fixture;

    if (
        select count(*)
        from jsimplelist_private.support_threads t
        where t.owner_id = f.owner_id
    ) <> 1 then
        raise exception 'Duplicate support enquiry created';
    end if;

    if (
        select count(*)
        from jsimplelist_private.support_messages m
        where m.thread_id = f.enquiry_id
    ) <> 2 then
        raise exception 'Duplicate support message created';
    end if;

    if (
        select count(*)
        from jsimplelist_private.support_email_outbox o
        join jsimplelist_private.support_messages m
            on m.id = o.message_id
        where m.thread_id = f.enquiry_id
          and o.recipient_id = f.staff_id
    ) <> 2 then
        raise exception 'Incorrect number of support email jobs';
    end if;

    raise notice 'PASS: support retries do not duplicate messages or emails';
end;
$$;

delete from auth.users
where id in (
    select owner_id from support_retry_fixture
    union all
    select stranger_id from support_retry_fixture
    union all
    select staff_id from support_retry_fixture
);

drop table support_retry_fixture;