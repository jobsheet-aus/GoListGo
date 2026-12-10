
/*
 * Exclusive notification delivery claims.
 *
 * Extend the existing push outbox using the
 * established support email delivery lifecycle.
 */

alter table jsimplelist.push_outbox
    add column claim_token uuid,
    add column claimed_until timestamptz,
    add column cancelled_at timestamptz,
    add column delivery_channel text,
    add column delivery_email text;


alter table jsimplelist.push_outbox
add constraint push_outbox_delivery_channel_check
check (
    delivery_channel in ('push', 'email')
);


-- Preserve historical successful push deliveries.

update jsimplelist.push_outbox
set delivery_channel = 'push'
where sent_at is not null;


drop index jsimplelist.push_outbox_pending_idx;


create index push_outbox_pending_idx
on jsimplelist.push_outbox (
    next_attempt_at,
    created_at
)
where sent_at is null
  and cancelled_at is null;


/*
 * Determine whether manual list notification
 * delivery remains authorised.
 *
 * Invitation acceptance and decline events have
 * different membership semantics and retain their
 * existing delivery eligibility.
 */

create function jsimplelist_private.notification_delivery_allowed(
    target_event_type text,
    target_list_id uuid,
    target_recipient_id uuid,
    target_actor_id uuid
)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select case
        when target_event_type in (
            'invitation_accepted',
            'invitation_declined'
        ) then true

        when target_event_type = 'list_updated' then
            target_recipient_id is distinct from target_actor_id

            and exists (
                select 1
                from jsimplelist.lists l
                where l.id = target_list_id
                  and l.deleted_at is null

                  and (
                      l.owner_id = target_recipient_id
                      or exists (
                          select 1
                          from jsimplelist.list_members m
                          where m.list_id = l.id
                            and m.user_id = target_recipient_id
                            and m.removed_at is null
                      )
                  )

                  and (
                      l.owner_id = target_actor_id
                      or exists (
                          select 1
                          from jsimplelist.list_members m
                          where m.list_id = l.id
                            and m.user_id = target_actor_id
                            and m.removed_at is null
                      )
                  )
            )

        else false
    end;
$$;


revoke all on function
    jsimplelist_private.notification_delivery_allowed(
        text, uuid, uuid, uuid
    )
from public, anon, authenticated, service_role;


/*
 * Claim one delivery job at a time.
 *
 * Keeping claims small avoids reserving jobs that
 * cannot be processed within the worker runtime.
 */

create function jsimplelist.claim_notification_delivery()
returns setof jsimplelist.push_outbox
language plpgsql
security definer
set search_path = ''
as $$
declare
    claim_time timestamptz := clock_timestamp();

begin

    /*
     * Retire obsolete or exhausted jobs.
     *
     * Active claims are left undisturbed.
     */

    update jsimplelist.push_outbox o
    set cancelled_at = claim_time,
        claim_token = null,
        claimed_until = null,
        last_error = case
            when not
                jsimplelist_private.notification_delivery_allowed(
                    o.event_type,
                    o.list_id,
                    o.recipient_user_id,
                    o.actor_user_id
                )
                then 'Notification access no longer available'

            when o.attempt_count >= 5
                then 'Delivery attempts exhausted'

            else 'Notification delivery expired'
        end

    where o.sent_at is null
      and o.cancelled_at is null

      and (
          o.claimed_until is null
          or o.claimed_until <= claim_time
      )

      and (
          o.attempt_count >= 5
          or o.created_at <=
              claim_time - interval '24 hours'

          or not
              jsimplelist_private.notification_delivery_allowed(
                  o.event_type,
                  o.list_id,
                  o.recipient_user_id,
                  o.actor_user_id
              )
      );


    /*
     * Claim the next available job atomically.
     */

    return query

    with candidate as (
        select o.id
        from jsimplelist.push_outbox o

        where o.sent_at is null
          and o.cancelled_at is null
          and o.next_attempt_at <= claim_time
          and o.attempt_count < 5

          and o.created_at >
              claim_time - interval '24 hours'

          and (
              o.claimed_until is null
              or o.claimed_until <= claim_time
          )

          and
              jsimplelist_private.notification_delivery_allowed(
                  o.event_type,
                  o.list_id,
                  o.recipient_user_id,
                  o.actor_user_id
              )

        order by o.created_at, o.id
        limit 1

        for update of o skip locked
    )

    update jsimplelist.push_outbox o
    set claim_token = gen_random_uuid(),
        claimed_until =
            claim_time + interval '10 minutes',

        attempt_count = o.attempt_count + 1,
        last_attempt_at = claim_time

    from candidate c
    where o.id = c.id

    returning o.*;

end;
$$;


/*
 * Revalidate a claimed job immediately before
 * external delivery.
 */

create function jsimplelist.validate_notification_delivery(
    p_job_id uuid,
    p_delivery_token uuid
)
returns boolean
language sql
security definer
set search_path = ''
as $$
    select exists (
        select 1
        from jsimplelist.push_outbox o

        where o.id = p_job_id
          and o.claim_token = p_delivery_token
          and o.claimed_until > clock_timestamp()
          and o.sent_at is null
          and o.cancelled_at is null

          and
              jsimplelist_private.notification_delivery_allowed(
                  o.event_type,
                  o.list_id,
                  o.recipient_user_id,
                  o.actor_user_id
              )
    );
$$;


/*
 * Record a delivery result only while the worker
 * owns the current claim.
 *
 * Supported outcomes:
 *
 * sent      - external provider accepted delivery
 * retry     - delivery remains unresolved
 * cancelled - delivery no longer appropriate
 */

create function jsimplelist.finish_notification_delivery(
    p_job_id uuid,
    p_delivery_token uuid,
    p_outcome text,
    p_channel text,
    p_error text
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
       or p_outcome is null
       or p_outcome not in (
           'sent',
           'retry',
           'cancelled'
       )
    then
        raise exception 'Invalid notification delivery outcome';
    end if;


    if p_channel is not null
       and p_channel not in ('push', 'email')
    then
        raise exception 'Invalid notification delivery channel';
    end if;


    if p_outcome = 'sent'
       and p_channel is null then
        raise exception 'Successful delivery requires a channel';
    end if;


    update jsimplelist.push_outbox o

    set sent_at = case
            when p_outcome = 'sent'
                then finished_at
            else null
        end,

        cancelled_at = case
            when p_outcome = 'cancelled'
                then finished_at

            when p_outcome = 'retry'
                and (
                    o.attempt_count >= 5
                    or o.created_at <=
                        finished_at - interval '24 hours'
                )
                then finished_at

            else null
        end,

        delivery_channel = case
            when p_outcome = 'sent'
                then p_channel
            else o.delivery_channel
        end,

        next_attempt_at = case
            when p_outcome = 'retry'
                then finished_at + interval '5 minutes'
            else o.next_attempt_at
        end,

        last_error = case
            when p_outcome = 'sent'
                then null
            else left(p_error, 2000)
        end,

        claim_token = null,
        claimed_until = null

    where o.id = p_job_id
      and o.claim_token = p_delivery_token
      and o.claimed_until > finished_at
      and o.sent_at is null
      and o.cancelled_at is null;

    return found;

end;
$$;


/*
 * Delivery claims are accessible only to
 * privileged server-side workers.
 */

revoke all on function
    jsimplelist.claim_notification_delivery(),
    jsimplelist.validate_notification_delivery(
        uuid, uuid
    ),
    jsimplelist.finish_notification_delivery(
        uuid, uuid, text, text, text
    )
from public, anon, authenticated, service_role;


grant execute on function
    jsimplelist.claim_notification_delivery(),
    jsimplelist.validate_notification_delivery(
        uuid, uuid
    ),
    jsimplelist.finish_notification_delivery(
        uuid, uuid, text, text, text
    )
to service_role;
