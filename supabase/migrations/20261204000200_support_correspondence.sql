-- Private support correspondence and administrative authority.

create table jsimplelist_private.support_staff (
    user_id uuid primary key
        references auth.users(id) on delete cascade,
    granted_at timestamptz not null default now()
);

create table jsimplelist_private.support_threads (
    id uuid primary key default gen_random_uuid(),
    owner_id uuid not null
        references auth.users(id) on delete cascade,
    subject text not null
        check (char_length(trim(subject)) between 1 and 100),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    closed_at timestamptz,
    closed_by uuid
        references auth.users(id) on delete set null
);

create table jsimplelist_private.support_messages (
    id uuid primary key default gen_random_uuid(),
    thread_id uuid not null
        references jsimplelist_private.support_threads(id)
        on delete cascade,
    sender_id uuid
        references auth.users(id) on delete set null,
    from_support boolean not null,
    body text not null
        check (char_length(trim(body)) between 1 and 3000),
    created_at timestamptz not null default now()
);

create table jsimplelist_private.support_message_reads (
    message_id uuid not null
        references jsimplelist_private.support_messages(id)
        on delete cascade,
    user_id uuid not null
        references auth.users(id)
        on delete cascade,
    primary key (message_id, user_id)
);

alter table jsimplelist_private.support_message_reads
enable row level security;

revoke all on table
    jsimplelist_private.support_message_reads
from public, anon, authenticated, service_role;


create table jsimplelist_private.support_restrictions (
    user_id uuid primary key
        references auth.users(id) on delete cascade,
    restricted_by uuid
        references auth.users(id) on delete set null,
    restricted_at timestamptz not null default now()
);

create index support_threads_owner_created_idx
on jsimplelist_private.support_threads (owner_id, created_at);

create index support_threads_updated_idx
on jsimplelist_private.support_threads (updated_at desc);

create index support_messages_thread_created_idx
on jsimplelist_private.support_messages (thread_id, created_at, id);

create index support_messages_sender_created_idx
on jsimplelist_private.support_messages (sender_id, created_at)
where not from_support;

alter table jsimplelist_private.support_staff
enable row level security;

alter table jsimplelist_private.support_threads
enable row level security;

alter table jsimplelist_private.support_messages
enable row level security;

alter table jsimplelist_private.support_restrictions
enable row level security;

revoke all on table
    jsimplelist_private.support_staff,
    jsimplelist_private.support_threads,
    jsimplelist_private.support_messages,
    jsimplelist_private.support_restrictions
from public, anon, authenticated, service_role;


-- Resolve the authenticated account against current verified identity.

create function jsimplelist_private.require_support_identity()
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    actor_id uuid := auth.uid();
begin
    if actor_id is null then
        raise exception 'Authentication required';
    end if;

    if jsimplelist_private.current_verified_email() is null then
        raise exception 'Verified email address required';
    end if;

    return actor_id;
end;
$$;


-- Serialise user submissions and restrictions per account.

create function jsimplelist_private.lock_support_account(
    target_user_id uuid
)
returns void
language sql
set search_path = ''
as $$
    select pg_catalog.pg_advisory_xact_lock(
        pg_catalog.hashtextextended(
            'golistgo:support:' || target_user_id::text,
            0
        )
    );
$$;


-- Administrative privileges are never derived from client input.

create function jsimplelist_private.is_support_staff(
    target_user_id uuid
)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (
        select 1
        from jsimplelist_private.support_staff s
        where s.user_id = target_user_id
    );
$$;


-- Hold the staff record during privileged mutations.

create function jsimplelist_private.require_support_staff(
    actor_id uuid
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
    perform 1
    from jsimplelist_private.support_staff s
    where s.user_id = actor_id
    for share;

    if not found then
        raise exception 'Support administration access required';
    end if;
end;
$$;


-- Enforce user submission restrictions and rolling limits.

create function jsimplelist_private.check_support_submission(
    actor_id uuid,
    new_thread boolean
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    cutoff timestamptz;
begin
    perform jsimplelist_private.lock_support_account(actor_id);

    cutoff := clock_timestamp() - interval '24 hours';

    if exists (
        select 1
        from jsimplelist_private.support_restrictions r
        where r.user_id = actor_id
    ) then
        raise exception 'Support submissions are restricted';
    end if;

    if new_thread and (
        select count(*)
        from jsimplelist_private.support_threads t
        where t.owner_id = actor_id
          and t.created_at > cutoff
    ) >= 3 then
        raise exception 'Daily new enquiry limit reached';
    end if;

    if (
        select count(*)
        from jsimplelist_private.support_messages m
        where m.sender_id = actor_id
          and not m.from_support
          and m.created_at > cutoff
    ) >= 20 then
        raise exception 'Daily support message limit reached';
    end if;
end;
$$;


-- Determine capabilities for the current account.

create function jsimplelist.get_support_access()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    actor_id uuid :=
        jsimplelist_private.require_support_identity();
begin
    return jsonb_build_object(
        'is_staff',
        jsimplelist_private.is_support_staff(actor_id),
        'restricted',
        exists (
            select 1
            from jsimplelist_private.support_restrictions r
            where r.user_id = actor_id
        )
    );
end;
$$;


-- Create an enquiry and its initial message atomically.

create function jsimplelist.create_support_thread(
    p_subject text,
    p_message text,
    p_request_id uuid default gen_random_uuid()
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    actor_id uuid :=
        jsimplelist_private.require_support_identity();
    new_thread_id uuid;
    submitted_at timestamptz;
begin
    if p_subject is null
       or char_length(p_subject) > 100
       or p_subject !~ '[^[:space:]]' then
        raise exception 'Subject must contain 1 to 100 characters';
    end if;

    if p_message is null
       or char_length(p_message) > 3000
       or p_message !~ '[^[:space:]]' then
        raise exception 'Message must contain 1 to 3000 characters';
    end if;

    if p_request_id is null then
        raise exception 'Invalid support request identifier';
    end if;

    perform jsimplelist_private.lock_support_account(actor_id);

    if exists (
        select 1
        from jsimplelist_private.support_threads
        where id = p_request_id
    ) then
        if exists (
            select 1
            from jsimplelist_private.support_threads t
            where t.id = p_request_id
              and t.owner_id = actor_id
              and t.subject = trim(p_subject)
              and (
                  select m.body = trim(p_message)
                  from jsimplelist_private.support_messages m
                  where m.thread_id = t.id
                  order by m.created_at, m.id
                  limit 1
              )
        ) then
            return p_request_id;
        end if;

        raise exception 'Support request identifier conflict';
    end if;

    perform jsimplelist_private.check_support_submission(
        actor_id, true
    );

    submitted_at := clock_timestamp();

    insert into jsimplelist_private.support_threads (
        id,
        owner_id,
        subject,
        created_at,
        updated_at
    )
    values (
        p_request_id,
        actor_id,
        trim(p_subject),
        submitted_at,
        submitted_at
    )
    returning id into new_thread_id;

    insert into jsimplelist_private.support_messages (
        thread_id,
        sender_id,
        from_support,
        body,
        created_at
    )
    values (
        new_thread_id,
        actor_id,
        false,
        trim(p_message),
        submitted_at
    );

    return new_thread_id;
end;
$$;


-- Retrieve the user's own enquiries or the administrative inbox.

create function jsimplelist.get_support_threads(
    p_staff_view boolean default false
)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    actor_id uuid :=
        jsimplelist_private.require_support_identity();
begin
    if p_staff_view is null then
        raise exception 'Invalid support view';
    end if;

    if p_staff_view
       and not jsimplelist_private.is_support_staff(actor_id) then
        raise exception 'Support administration access required';
    end if;

    return coalesce((
        select jsonb_agg(
            jsonb_build_object(
                'id', t.id,
                'subject', t.subject,
                'created_at', t.created_at,
                'updated_at', t.updated_at,
                'closed_at', t.closed_at,
                'latest_message', m.body,
                'latest_from_support', m.from_support,
                'unread', exists (
                    select 1
                    from jsimplelist_private.support_messages sm
                    where sm.thread_id = t.id
                      and sm.from_support <> p_staff_view
                      and sm.sender_id is distinct from actor_id
                      and not exists (
                          select 1
                          from jsimplelist_private.support_message_reads r
                          where r.message_id = sm.id
                            and r.user_id = actor_id
                      )
                )
            )
            ||
            case when p_staff_view then
                jsonb_build_object(
                    'owner_id', t.owner_id,
                    'owner_email', u.email,
                    'owner_display_name', p.display_name,
                    'owner_restricted', exists (
                        select 1
                        from jsimplelist_private.support_restrictions r
                        where r.user_id = t.owner_id
                    )
                )
            else '{}'::jsonb end
            order by t.updated_at desc, t.id
        )
        from jsimplelist_private.support_threads t
        join auth.users u on u.id = t.owner_id
        left join jsimplelist.profiles p
            on p.user_id = t.owner_id
        left join lateral (
            select sm.body, sm.from_support
            from jsimplelist_private.support_messages sm
            where sm.thread_id = t.id
            order by sm.created_at desc, sm.id desc
            limit 1
        ) m on true
        where p_staff_view or t.owner_id = actor_id
    ), '[]'::jsonb);
end;
$$;


-- Read correspondence without disclosing administrator identities.

create function jsimplelist.get_support_messages(
    p_thread_id uuid,
    p_staff_view boolean default false
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    actor_id uuid :=
        jsimplelist_private.require_support_identity();
    result jsonb;
begin
    if p_staff_view is null then
        raise exception 'Invalid support view';
    end if;

    if p_staff_view
       and not jsimplelist_private.is_support_staff(actor_id) then
        raise exception 'Support administration access required';
    end if;

    if not exists (
        select 1
        from jsimplelist_private.support_threads t
        where t.id = p_thread_id
          and (p_staff_view or t.owner_id = actor_id)
    ) then
        raise exception 'Enquiry not found or access denied';
    end if;

    with correspondence as materialized (
            select m.*
            from jsimplelist_private.support_messages m
            where m.thread_id = p_thread_id
        ),
        recorded_reads as (
            insert into jsimplelist_private.support_message_reads (
                message_id,
                user_id
            )
            select m.id, actor_id
            from correspondence m
            where m.from_support <> p_staff_view
              and m.sender_id is distinct from actor_id
            on conflict (message_id, user_id) do nothing
        )
        select coalesce(
            jsonb_agg(
                jsonb_build_object(
                    'id', m.id,
                    'body', m.body,
                    'from_support', m.from_support,
                    'created_at', m.created_at
                )
                ||
                case when p_staff_view then
                    jsonb_build_object('sender_id', m.sender_id)
                else '{}'::jsonb end
                order by m.created_at, m.id
            ),
            '[]'::jsonb
        )
        into result
        from correspondence m;

    return result;
end;
$$;


-- Append a message to an existing open enquiry.

create function jsimplelist.send_support_message(
    p_thread_id uuid,
    p_message text,
    p_as_support boolean default false,
    p_request_id uuid default gen_random_uuid()
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    actor_id uuid :=
        jsimplelist_private.require_support_identity();
    thread_closed_at timestamptz;
    message_id uuid;
    submitted_at timestamptz;
begin
    if p_as_support is null then
        raise exception 'Invalid sender role';
    end if;

    if p_message is null
       or char_length(p_message) > 3000
       or p_message !~ '[^[:space:]]' then
        raise exception 'Message must contain 1 to 3000 characters';
    end if;

    if p_request_id is null then
        raise exception 'Invalid support request identifier';
    end if;

    perform jsimplelist_private.lock_support_account(actor_id);

    if p_as_support then
        perform jsimplelist_private.require_support_staff(actor_id);
    end if;

    if exists (
        select 1
        from jsimplelist_private.support_messages
        where id = p_request_id
    ) then
        if exists (
            select 1
            from jsimplelist_private.support_messages m
            join jsimplelist_private.support_threads t
                on t.id = m.thread_id
            where m.id = p_request_id
              and m.thread_id = p_thread_id
              and m.sender_id = actor_id
              and m.from_support = p_as_support
              and m.body = trim(p_message)
              and (p_as_support or t.owner_id = actor_id)
        ) then
            return p_request_id;
        end if;

        raise exception 'Support request identifier conflict';
    end if;

    if not p_as_support then
        perform jsimplelist_private.check_support_submission(
            actor_id, false
        );
    end if;

    select t.closed_at
    into thread_closed_at
    from jsimplelist_private.support_threads t
    where t.id = p_thread_id
      and (p_as_support or t.owner_id = actor_id)
    for update;

    if not found then
        raise exception 'Enquiry not found or access denied';
    end if;

    if thread_closed_at is not null then
        raise exception 'This enquiry is closed';
    end if;

    submitted_at := clock_timestamp();

    insert into jsimplelist_private.support_messages (
        id,
        thread_id,
        sender_id,
        from_support,
        body,
        created_at
    )
    values (
        p_request_id,
        p_thread_id,
        actor_id,
        p_as_support,
        trim(p_message),
        submitted_at
    )
    returning id into message_id;

    update jsimplelist_private.support_threads
    set updated_at = submitted_at
    where id = p_thread_id;

    return message_id;
end;
$$;


-- Staff may close or reopen an enquiry.

create function jsimplelist.set_support_thread_closed(
    p_thread_id uuid,
    p_closed boolean
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    actor_id uuid :=
        jsimplelist_private.require_support_identity();
begin
    perform jsimplelist_private.require_support_staff(actor_id);

    if p_closed is null then
        raise exception 'Invalid enquiry status';
    end if;

    perform 1
    from jsimplelist_private.support_threads
    where id = p_thread_id
    for update;

    if not found then
        raise exception 'Enquiry not found';
    end if;

    update jsimplelist_private.support_threads
    set closed_at = case
            when p_closed then clock_timestamp()
            else null
        end,
        closed_by = case
            when p_closed then actor_id
            else null
        end,
        updated_at = clock_timestamp()
    where id = p_thread_id
      and (closed_at is not null) <> p_closed;
end;
$$;


-- Restrict abusive support submissions without affecting list access.

create function jsimplelist.set_support_restriction(
    p_user_id uuid,
    p_restricted boolean
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    actor_id uuid :=
        jsimplelist_private.require_support_identity();
begin
    if p_user_id is null or p_restricted is null then
        raise exception 'Invalid support restriction';
    end if;

    perform jsimplelist_private.lock_support_account(p_user_id);
    perform jsimplelist_private.require_support_staff(actor_id);

    if p_restricted then
        if jsimplelist_private.is_support_staff(p_user_id) then
            raise exception 'Support administrators cannot be restricted';
        end if;

        if not exists (
            select 1
            from jsimplelist_private.support_threads
            where owner_id = p_user_id
        ) then
            raise exception 'No support correspondence found';
        end if;

        insert into jsimplelist_private.support_restrictions (
            user_id,
            restricted_by
        )
        values (
            p_user_id,
            actor_id
        )
        on conflict (user_id) do nothing;
    else
        delete from jsimplelist_private.support_restrictions
        where user_id = p_user_id;
    end if;
end;
$$;


-- Private helpers are not callable by application clients.

revoke all on function
    jsimplelist_private.require_support_identity(),
    jsimplelist_private.lock_support_account(uuid),
    jsimplelist_private.is_support_staff(uuid),
    jsimplelist_private.require_support_staff(uuid),
    jsimplelist_private.check_support_submission(uuid, boolean)
from public, anon, authenticated, service_role;


-- Expose only the deliberately defined authenticated operations.

revoke all on function
    jsimplelist.get_support_access(),
    jsimplelist.create_support_thread(text, text, uuid),
    jsimplelist.get_support_threads(boolean),
    jsimplelist.get_support_messages(uuid, boolean),
    jsimplelist.send_support_message(uuid, text, boolean, uuid),
    jsimplelist.set_support_thread_closed(uuid, boolean),
    jsimplelist.set_support_restriction(uuid, boolean)
from public, anon, authenticated, service_role;

grant execute on function
    jsimplelist.get_support_access(),
    jsimplelist.create_support_thread(text, text, uuid),
    jsimplelist.get_support_threads(boolean),
    jsimplelist.get_support_messages(uuid, boolean),
    jsimplelist.send_support_message(uuid, text, boolean, uuid),
    jsimplelist.set_support_thread_closed(uuid, boolean),
    jsimplelist.set_support_restriction(uuid, boolean)
to authenticated;