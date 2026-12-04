-- Verify support notification routing and exclusive delivery claims.

create temporary table support_email_fixture (
    owner_id uuid,
    staff_id uuid,
    stranger_id uuid,
    thread_id uuid
);

insert into support_email_fixture
select gen_random_uuid(),
       gen_random_uuid(),
       gen_random_uuid(),
       null::uuid;

insert into auth.users (id, email, email_confirmed_at)
select owner_id, owner_id::text || '@example.invalid', now()
from support_email_fixture
union all
select staff_id, staff_id::text || '@example.invalid', now()
from support_email_fixture
union all
select stranger_id, stranger_id::text || '@example.invalid', now()
from support_email_fixture;

insert into jsimplelist_private.support_staff (user_id)
select staff_id from support_email_fixture;

grant select, update on support_email_fixture
to authenticated;

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from support_email_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    update support_email_fixture
    set thread_id = jsimplelist.create_support_thread(
        'Notification test',
        'Private user message'
    );

    begin
        perform jsimplelist.claim_support_email_jobs();

        raise exception 'Ordinary user claimed email jobs'
            using errcode = 'XX000';
    exception when insufficient_privilege then
        null;
    end;

    select * into f from support_email_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.staff_id)::text,
        true
    );

    perform jsimplelist.send_support_message(
        f.thread_id,
        'Private support reply',
        true
    );

    begin
        perform jsimplelist.claim_support_email_jobs();

        raise exception 'Support administrator claimed email jobs'
            using errcode = 'XX000';
    exception when insufficient_privilege then
        null;
    end;
end;
$$;

reset role;


-- The user message must notify staff, and the staff reply
-- must notify the owner. Neither may notify a stranger.

do $$
declare
    f record;
begin
    select * into f from support_email_fixture;

    if (
        select count(*)
        from jsimplelist_private.support_email_outbox o
        join jsimplelist_private.support_messages m
            on m.id = o.message_id
        where m.thread_id = f.thread_id
    ) <> 2 then
        raise exception 'Incorrect number of support notifications';
    end if;

    if not exists (
        select 1
        from jsimplelist_private.support_email_outbox o
        join jsimplelist_private.support_messages m
            on m.id = o.message_id
        where m.thread_id = f.thread_id
          and not m.from_support
          and o.recipient_id = f.staff_id
    ) then
        raise exception 'Staff notification missing';
    end if;

    if not exists (
        select 1
        from jsimplelist_private.support_email_outbox o
        join jsimplelist_private.support_messages m
            on m.id = o.message_id
        where m.thread_id = f.thread_id
          and m.from_support
          and o.recipient_id = f.owner_id
    ) then
        raise exception 'User notification missing';
    end if;

    if exists (
        select 1
        from jsimplelist_private.support_email_outbox
        where recipient_id = f.stranger_id
    ) then
        raise exception 'Unrelated account received notification';
    end if;
end;
$$;


-- Claims must be exclusive and completion must require
-- the corresponding delivery token.

set local role service_role;

do $$
declare
    job record;
    claimed integer := 0;
begin
    for job in
        select * from jsimplelist.claim_support_email_jobs()
    loop
        claimed := claimed + 1;

        if jsimplelist.finish_support_email_job(
            job.job_id,
            gen_random_uuid(),
            true
        ) then
            raise exception 'Incorrect delivery token accepted';
        end if;

        if exists (
            select 1
            from jsimplelist.claim_support_email_jobs()
        ) then
            raise exception 'Existing email claim was duplicated';
        end if;

        if not jsimplelist.finish_support_email_job(
            job.job_id,
            job.delivery_token,
            not job.from_support
        ) then
            raise exception 'Valid delivery outcome rejected';
        end if;

        if jsimplelist.finish_support_email_job(
            job.job_id,
            job.delivery_token,
            true
        ) then
            raise exception 'Completed delivery token reused';
        end if;
    end loop;

    if claimed <> 2 then
        raise exception 'Unexpected number of claimed notifications';
    end if;

    if exists (
        select 1
        from jsimplelist.claim_support_email_jobs()
    ) then
        raise exception 'Sent or deferred notification reclaimed';
    end if;
end;
$$;

reset role;


-- Failed notification delivery must preserve correspondence.

do $$
declare
    f record;
begin
    select * into f from support_email_fixture;

    if (
        select count(*)
        from jsimplelist_private.support_messages
        where thread_id = f.thread_id
    ) <> 2 then
        raise exception 'Delivery failure removed correspondence';
    end if;

    if not exists (
        select 1
        from jsimplelist_private.support_email_outbox o
        join jsimplelist_private.support_messages m
            on m.id = o.message_id
        where m.thread_id = f.thread_id
          and m.from_support
          and o.sent_at is null
          and o.cancelled_at is null
          and o.claim_token is null
          and o.next_attempt_at > clock_timestamp()
    ) then
        raise exception 'Failed delivery was not deferred';
    end if;
end;
$$;


-- Retry an unsuccessful delivery using the original address.

update jsimplelist_private.support_email_outbox o
set next_attempt_at = clock_timestamp() - interval '1 second'
from support_email_fixture f
where o.recipient_id = f.owner_id
  and o.sent_at is null;

grant select on support_email_fixture to service_role;

set local role service_role;

do $$
declare
    f record;
    job record;
begin
    select * into f from support_email_fixture;

    select *
    into strict job
    from jsimplelist.claim_support_email_jobs();

    if job.recipient_email is distinct from
        (f.owner_id::text || '@example.invalid') then
        raise exception 'Retry did not preserve recipient address';
    end if;

    if not jsimplelist.finish_support_email_job(
        job.job_id,
        job.delivery_token,
        false
    ) then
        raise exception 'Retried delivery outcome rejected';
    end if;

    raise notice 'PASS: retry preserves original recipient address';
end;
$$;

reset role;


-- Cancel a previously attempted notification if the verified
-- recipient address changes.

update auth.users u
set email = 'updated-' || u.id::text || '@example.invalid'
from support_email_fixture f
where u.id = f.owner_id;

update jsimplelist_private.support_email_outbox o
set next_attempt_at = clock_timestamp() - interval '1 second'
from support_email_fixture f
where o.recipient_id = f.owner_id
  and o.sent_at is null;

set local role service_role;

do $$
begin
    if exists (
        select 1
        from jsimplelist.claim_support_email_jobs()
    ) then
        raise exception 'Changed recipient address was retried';
    end if;
end;
$$;

reset role;

do $$
declare
    f record;
begin
    select * into f from support_email_fixture;

    if not exists (
        select 1
        from jsimplelist_private.support_email_outbox o
        join jsimplelist_private.support_messages m
            on m.id = o.message_id
        where m.thread_id = f.thread_id
          and o.recipient_id = f.owner_id
          and o.cancelled_at is not null
          and o.sent_at is null
          and o.claim_token is null
          and o.claimed_until is null
    ) then
        raise exception 'Changed recipient notification was not cancelled';
    end if;

    raise notice 'PASS: changed recipient address cancels retry';
end;
$$;


-- A new notification must resolve the current verified address
-- when it is claimed for the first time.

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from support_email_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.staff_id)::text,
        true
    );

    perform jsimplelist.send_support_message(
        f.thread_id,
        'Another support reply',
        true
    );
end;
$$;

reset role;

update auth.users u
set email = 'current-' || u.id::text || '@example.invalid'
from support_email_fixture f
where u.id = f.owner_id;

set local role service_role;

do $$
declare
    f record;
    job record;
begin
    select * into f from support_email_fixture;

    select *
    into strict job
    from jsimplelist.claim_support_email_jobs();

    if job.recipient_email is distinct from
        ('current-' || f.owner_id::text || '@example.invalid') then
        raise exception 'First delivery used an obsolete address';
    end if;

    if not jsimplelist.finish_support_email_job(
        job.job_id,
        job.delivery_token,
        true
    ) then
        raise exception 'New notification could not be completed';
    end if;

    raise notice 'PASS: first delivery resolves current verified address';
end;
$$;

reset role;

revoke select on support_email_fixture from service_role;


-- Revoked administrators must not receive queued notifications.

set local role authenticated;

do $$
declare
    f record;
begin
    select * into f from support_email_fixture;

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object('sub', f.owner_id)::text,
        true
    );

    perform jsimplelist.send_support_message(
        f.thread_id,
        'Another user reply'
    );
end;
$$;

reset role;

delete from jsimplelist_private.support_staff
where user_id = (
    select staff_id from support_email_fixture
);

set local role service_role;

do $$
begin
    if exists (
        select 1
        from jsimplelist.claim_support_email_jobs()
    ) then
        raise exception 'Former administrator received queued email';
    end if;
end;
$$;

reset role;


-- Account deletion must remove correspondence and its email jobs.

delete from auth.users
where id = (
    select owner_id from support_email_fixture
);

do $$
begin
    if exists (
        select 1
        from jsimplelist_private.support_email_outbox o
        join support_email_fixture f
            on o.recipient_id in (f.owner_id, f.staff_id)
    ) then
        raise exception 'Deleted correspondence retained email jobs';
    end if;

    raise notice 'PASS: support email notification outbox';
end;
$$;

delete from auth.users
where id in (
    select staff_id from support_email_fixture
    union all
    select stranger_id from support_email_fixture
);

drop table support_email_fixture;