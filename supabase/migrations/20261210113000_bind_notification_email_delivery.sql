
/*
 * Bind email fallback to the current verified
 * recipient address before contacting the provider.
 *
 * Once email delivery begins, subsequent retries
 * must not switch back to Firebase push delivery.
 */

create function jsimplelist.prepare_notification_email(
    p_job_id uuid,
    p_delivery_token uuid
)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
    recipient_email text;

begin

    update jsimplelist.push_outbox o

    set delivery_channel = 'email',

        delivery_email = coalesce(
            o.delivery_email,
            lower(trim(u.email))
        )

    from auth.users u

    where o.id = p_job_id
      and o.claim_token = p_delivery_token
      and o.claimed_until > clock_timestamp()

      and o.sent_at is null
      and o.cancelled_at is null

      -- Manual update notifications use email
      -- fallback. Existing invitation outcome
      -- notifications retain their push behaviour.

      and o.event_type = 'list_updated'

      and (
          o.delivery_channel is null
          or o.delivery_channel = 'email'
      )

      and u.id = o.recipient_user_id
      and u.email_confirmed_at is not null
      and nullif(trim(u.email), '') is not null

      and (
          o.delivery_email is null
          or o.delivery_email = lower(trim(u.email))
      )

      and
          jsimplelist_private.notification_delivery_allowed(
              o.event_type,
              o.list_id,
              o.recipient_user_id,
              o.actor_user_id
          )

    returning o.delivery_email
    into recipient_email;

    return recipient_email;

end;
$$;


/*
 * Extend delivery validation to include the
 * previously bound email address.
 */

create or replace function jsimplelist.validate_notification_delivery(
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

          and (
              o.delivery_channel is distinct from 'email'

              or exists (
                  select 1
                  from auth.users u

                  where u.id = o.recipient_user_id
                    and u.email_confirmed_at is not null

                    and o.delivery_email =
                        lower(trim(u.email))
              )
          )
    );
$$;


/*
 * Prevent successful delivery acknowledgement
 * through a different channel after email binding.
 */

create function jsimplelist_private.protect_notification_delivery_channel()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin

    if old.delivery_channel = 'email' then

        if new.delivery_channel is distinct from 'email'
           or new.delivery_email is distinct from old.delivery_email
        then
            raise exception
                'Notification email delivery binding cannot change';
        end if;

    end if;

    return new;

end;
$$;


create trigger push_outbox_protect_delivery_channel
before update
on jsimplelist.push_outbox
for each row
execute function
    jsimplelist_private.protect_notification_delivery_channel();


revoke all on function
    jsimplelist.prepare_notification_email(uuid, uuid),
    jsimplelist.validate_notification_delivery(uuid, uuid),
    jsimplelist_private.protect_notification_delivery_channel()
from public, anon, authenticated, service_role;


grant execute on function
    jsimplelist.prepare_notification_email(uuid, uuid),
    jsimplelist.validate_notification_delivery(uuid, uuid)
to service_role;
