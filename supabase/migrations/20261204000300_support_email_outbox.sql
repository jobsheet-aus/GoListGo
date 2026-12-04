-- Durable email notifications for support correspondence.
-- Correspondence remains authoritative; email is notification only.

create table jsimplelist_private.support_email_outbox (
    id uuid primary key default gen_random_uuid(),
    message_id uuid not null
        references jsimplelist_private.support_messages(id)
        on delete cascade,
    recipient_id uuid not null
        references auth.users(id)
        on delete cascade,
    created_at timestamptz not null default now(),
    next_attempt_at timestamptz not null default now(),
    attempt_count integer not null default 0
        check (attempt_count >= 0),
    claim_token uuid,
    claimed_until timestamptz,
    delivery_email text,
    sent_at timestamptz,
    cancelled_at timestamptz,

    unique (message_id, recipient_id)
);

create index support_email_outbox_pending_idx
on jsimplelist_private.support_email_outbox (
    next_attempt_at,
    created_at
)
where sent_at is null
  and cancelled_at is null;

alter table jsimplelist_private.support_email_outbox
enable row level security;

revoke all on table
    jsimplelist_private.support_email_outbox
from public, anon, authenticated, service_role;


-- Queue notifications in the same transaction as the message.

create function jsimplelist_private.enqueue_support_email()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if new.from_support then
        insert into jsimplelist_private.support_email_outbox (
            message_id,
            recipient_id
        )
        select new.id, t.owner_id
        from jsimplelist_private.support_threads t
        where t.id = new.thread_id
          and t.owner_id is distinct from new.sender_id;

    else
        insert into jsimplelist_private.support_email_outbox (
            message_id,
            recipient_id
        )
        select new.id, s.user_id
        from jsimplelist_private.support_staff s
        where s.user_id is distinct from new.sender_id;
    end if;

    return new;
end;
$$;

revoke all on function
    jsimplelist_private.enqueue_support_email()
from public, anon, authenticated, service_role;

create trigger support_messages_enqueue_email
after insert
on jsimplelist_private.support_messages
for each row
execute function jsimplelist_private.enqueue_support_email();


-- Atomically claim a bounded batch for server-side email delivery.
-- Expired claims may be recovered by subsequent worker invocations.

create function jsimplelist.claim_support_email_jobs()
returns table (
    job_id uuid,
    delivery_token uuid,
    recipient_email text,
    from_support boolean
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    claim_time timestamptz := clock_timestamp();
begin
    -- Cancel expired notifications and exhausted delivery attempts.
    update jsimplelist_private.support_email_outbox o
    set cancelled_at = claim_time,
        claim_token = null,
        claimed_until = null
    where o.sent_at is null
      and o.cancelled_at is null
      and (
          o.claimed_until is null
          or o.claimed_until <= claim_time
      )
      and (
          o.attempt_count >= 5
          or o.created_at <= claim_time - interval '24 hours'
      );

    -- Do not deliver to unverified accounts, former administrators
    -- or addresses that have changed since the first delivery attempt.
    update jsimplelist_private.support_email_outbox o
    set cancelled_at = claim_time,
        claim_token = null,
        claimed_until = null
    from jsimplelist_private.support_messages m
    where o.message_id = m.id
      and o.sent_at is null
      and o.cancelled_at is null
      and (
          o.claimed_until is null
          or o.claimed_until <= claim_time
      )
      and (
          not exists (
              select 1
              from auth.users u
              where u.id = o.recipient_id
                and u.email_confirmed_at is not null
                and nullif(trim(u.email), '') is not null
                and (
                    o.delivery_email is null
                    or o.delivery_email = lower(trim(u.email))
                )
          )
          or (
              not m.from_support
              and not exists (
                  select 1
                  from jsimplelist_private.support_staff s
                  where s.user_id = o.recipient_id
              )
          )
      );

    return query
    with candidates as (
        select o.id, lower(trim(u.email)) as current_email
        from jsimplelist_private.support_email_outbox o
        join jsimplelist_private.support_messages m
            on m.id = o.message_id
        join auth.users u
            on u.id = o.recipient_id
        where o.sent_at is null
          and o.cancelled_at is null
          and o.next_attempt_at <= claim_time
          and o.attempt_count < 5
          and o.created_at > claim_time - interval '24 hours'
          and (
              o.claimed_until is null
              or o.claimed_until <= claim_time
          )
          and u.email_confirmed_at is not null
          and nullif(trim(u.email), '') is not null
          and (
              o.delivery_email is null
              or o.delivery_email = lower(trim(u.email))
          )
          and (
              m.from_support
              or exists (
                  select 1
                  from jsimplelist_private.support_staff s
                  where s.user_id = o.recipient_id
              )
          )
        order by o.created_at, o.id
        limit 20
        for update of o skip locked
    ),
    claimed as (
        update jsimplelist_private.support_email_outbox o
        set claim_token = gen_random_uuid(),
            claimed_until = claim_time + interval '10 minutes',
            attempt_count = o.attempt_count + 1,
            delivery_email = coalesce(
                o.delivery_email,
                c.current_email
            )
        from candidates c
        where o.id = c.id
        returning o.id,
                  o.claim_token,
                  o.delivery_email,
                  o.message_id
    )
    select c.id,
           c.claim_token,
           c.delivery_email,
           m.from_support
    from claimed c
    join jsimplelist_private.support_messages m
        on m.id = c.message_id;
end;
$$;


-- Only the current delivery claim can record its outcome.

create function jsimplelist.finish_support_email_job(
    p_job_id uuid,
    p_delivery_token uuid,
    p_sent boolean
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
    finished_at timestamptz := clock_timestamp();
begin
    if p_job_id is null
       or p_delivery_token is null
       or p_sent is null then
        raise exception 'Invalid support delivery outcome';
    end if;

    update jsimplelist_private.support_email_outbox o
    set sent_at = case
            when p_sent then finished_at
            else null
        end,
        cancelled_at = case
            when not p_sent
                 and (
                     o.attempt_count >= 5
                     or o.created_at <=
                        finished_at - interval '24 hours'
                 )
                then finished_at
            else null
        end,
        next_attempt_at = case
            when p_sent then o.next_attempt_at
            else finished_at + interval '5 minutes'
        end,
        claim_token = null,
        claimed_until = null
    where o.id = p_job_id
      and o.claim_token = p_delivery_token
      and o.sent_at is null
      and o.cancelled_at is null;

    return found;
end;
$$;


-- Only privileged server-side workers may claim and finish jobs.

revoke all on function
    jsimplelist.claim_support_email_jobs(),
    jsimplelist.finish_support_email_job(uuid, uuid, boolean)
from public, anon, authenticated, service_role;

grant execute on function
    jsimplelist.claim_support_email_jobs(),
    jsimplelist.finish_support_email_job(uuid, uuid, boolean)
to service_role;