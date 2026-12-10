
/*
 * Manual shared-list update notifications.
 *
 * Extend the existing persistent notification and
 * durable delivery infrastructure.
 */

alter table jsimplelist.notifications
drop constraint notifications_event_type_check;

alter table jsimplelist.notifications
add constraint notifications_event_type_check
check (
    event_type in (
        'invitation_accepted',
        'invitation_declined',
        'list_updated'
    )
);


alter table jsimplelist.push_outbox
drop constraint push_outbox_event_type_check;

alter table jsimplelist.push_outbox
add constraint push_outbox_event_type_check
check (
    event_type in (
        'invitation_accepted',
        'invitation_declined',
        'list_updated'
    )
);


/*
 * Private request ledger.
 *
 * One record per successful manual notification
 * request, irrespective of the number of recipients.
 */

create table jsimplelist_private.list_notification_requests (
    request_id uuid primary key,

    sender_user_id uuid not null
        references auth.users(id)
        on delete cascade,

    list_id uuid not null
        references jsimplelist.lists(id)
        on delete cascade,

    recipient_count integer not null
        check (recipient_count > 0),

    created_at timestamptz not null
        default clock_timestamp()
);


create index list_notification_requests_sender_idx
on jsimplelist_private.list_notification_requests (
    sender_user_id,
    created_at desc
);


create index list_notification_requests_sender_list_idx
on jsimplelist_private.list_notification_requests (
    sender_user_id,
    list_id,
    created_at desc
);


alter table jsimplelist_private.list_notification_requests
enable row level security;


revoke all
on table jsimplelist_private.list_notification_requests
from public, anon, authenticated;


/*
 * Extend the existing transactional outbox trigger.
 *
 * Invitation notification behaviour remains unchanged.
 */

create or replace function jsimplelist.enqueue_notification_push()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if new.event_type in (
        'invitation_accepted',
        'invitation_declined',
        'list_updated'
    ) then
        insert into jsimplelist.push_outbox (
            notification_id,
            recipient_user_id,
            event_type,
            list_id,
            actor_user_id,
            source_invitation_id,
            list_name,
            actor_display_name
        )
        values (
            new.id,
            new.recipient_user_id,
            new.event_type,
            new.list_id,
            new.actor_user_id,
            new.source_invitation_id,
            new.list_name,
            new.actor_display_name
        )
        on conflict (notification_id)
        do nothing;
    end if;

    return new;
end;
$$;


revoke all
on function jsimplelist.enqueue_notification_push()
from public, anon, authenticated;


/*
 * Authoritative manual notification entry point.
 *
 * The client supplies only the target list and a
 * request identity. Sender identity, recipient
 * selection and message contents are server-owned.
 */

create or replace function jsimplelist.notify_list_members(
    target_list_id uuid,
    target_request_id uuid
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    sender_id uuid := auth.uid();

    list_record jsimplelist.lists%rowtype;

    previous_request
        jsimplelist_private.list_notification_requests%rowtype;

    sender_name text;
    recipients uuid[];
    recipient_count integer;
    daily_count bigint;
    request_time timestamptz;

    -- Centralised server-side notification policy.
    list_cooldown constant interval :=
        interval '1 minute';

    daily_window constant interval :=
        interval '24 hours';

    daily_limit constant integer := 50;

begin
    if sender_id is null then
        raise exception 'Authentication required';
    end if;

    if target_list_id is null
       or target_request_id is null then
        raise exception 'List and request identity required';
    end if;


    /*
     * Require an existing verified account.
     */

    if not exists (
        select 1
        from auth.users as account
        where account.id = sender_id
          and account.email_confirmed_at is not null
          and nullif(trim(account.email), '') is not null
    ) then
        raise exception 'Verified email address required';
    end if;


    /*
     * Serialise notification requests from the
     * same sender across all lists.
     *
     * This prevents concurrent requests from
     * independently passing the rate limits.
     */

    perform pg_catalog.pg_advisory_xact_lock(
        pg_catalog.hashtextextended(
            'manual-list-notification:' ||
            sender_id::text,
            0
        )
    );

    request_time := clock_timestamp();


    /*
     * Verify the target list and current access.
     */

    select *
    into list_record
    from jsimplelist.lists
    where id = target_list_id
      and deleted_at is null
    for share;

    if not found then
        raise exception 'List not found or access denied';
    end if;

    if list_record.owner_id <> sender_id then
        perform 1
        from jsimplelist.list_members as membership
        where membership.list_id = target_list_id
          and membership.user_id = sender_id
          and membership.removed_at is null
        for share;

        if not found then
            raise exception 'List not found or access denied';
        end if;
    end if;


    /*
     * A previously committed request must never
     * generate a second set of notifications.
     */

    select *
    into previous_request
    from jsimplelist_private.list_notification_requests
    where request_id = target_request_id;

    if found then
        if previous_request.sender_user_id <> sender_id
           or previous_request.list_id <> target_list_id then
            raise exception 'Notification request identity mismatch';
        end if;

        return jsonb_build_object(
            'status', 'already_queued',
            'recipient_count',
            previous_request.recipient_count
        );
    end if;


    /*
     * Derive eligible recipients from current
     * authoritative membership.
     *
     * The owner is included independently of
     * membership row representation.
     */

    select array_agg(
        eligible.user_id
        order by eligible.user_id
    )
    into recipients
    from (
        select membership.user_id
        from jsimplelist.list_members as membership
        where membership.list_id = target_list_id
          and membership.removed_at is null

        union

        select list_record.owner_id
    ) as eligible
    where eligible.user_id <> sender_id;


    recipient_count :=
        coalesce(cardinality(recipients), 0);

    if recipient_count = 0 then
        return jsonb_build_object(
            'status', 'no_recipients',
            'recipient_count', 0
        );
    end if;


    /*
     * Apply rate limits only to requests that
     * have eligible recipients.
     */

    if exists (
        select 1
        from jsimplelist_private.list_notification_requests
        where sender_user_id = sender_id
          and list_id = target_list_id
          and created_at > request_time - list_cooldown
    ) then
        raise exception 'Please wait before notifying this list again';
    end if;


    select count(*)
    into daily_count
    from jsimplelist_private.list_notification_requests
    where sender_user_id = sender_id
      and created_at > request_time - daily_window;

    if daily_count >= daily_limit then
        raise exception 'Daily notification limit reached';
    end if;


    /*
     * Never accept arbitrary notification text,
     * recipient addresses or sender names from
     * the client.
     */

    select nullif(trim(profile.display_name), '')
    into sender_name
    from jsimplelist.profiles as profile
    where profile.user_id = sender_id;

    sender_name := coalesce(
        sender_name,
        'A list member'
    );


    /*
     * Persist the request and all recipient
     * notifications in one database transaction.
     *
     * The existing trigger creates matching
     * durable outbox records automatically.
     */

    insert into jsimplelist_private.list_notification_requests (
        request_id,
        sender_user_id,
        list_id,
        recipient_count,
        created_at
    )
    values (
        target_request_id,
        sender_id,
        target_list_id,
        recipient_count,
        request_time
    );


    insert into jsimplelist.notifications (
        recipient_user_id,
        event_type,
        list_id,
        actor_user_id,
        source_invitation_id,
        list_name,
        actor_display_name
    )
    select
        recipient.user_id,
        'list_updated',
        target_list_id,
        sender_id,
        null,
        list_record.name,
        sender_name
    from unnest(recipients) as recipient(user_id);


    return jsonb_build_object(
        'status', 'queued',
        'recipient_count', recipient_count
    );
end;
$$;


revoke all
on function jsimplelist.notify_list_members(uuid, uuid)
from public, anon, authenticated;


grant execute
on function jsimplelist.notify_list_members(uuid, uuid)
to authenticated;
