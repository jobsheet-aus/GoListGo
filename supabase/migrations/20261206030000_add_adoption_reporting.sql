
-- Private, aggregate-only application adoption reporting.
-- Credentials and login activation are provisioned separately.

create role analytics_reporter
    nologin
    nosuperuser
    nocreatedb
    nocreaterole
    noinherit
    noreplication
    nobypassrls;

create schema reporting;

revoke all on schema reporting
from public, anon, authenticated;

grant usage on schema reporting
to analytics_reporter;


create function reporting.golistgo_adoption(
    reporting_days integer
)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    report_end timestamptz := now();
    report_start timestamptz;
    result jsonb;
begin
    if reporting_days is null or reporting_days < 1 then
        raise exception 'Reporting days must be positive';
    end if;

    report_start :=
        report_end - reporting_days * interval '24 hours';

    with active_accounts as (
        select
            id,
            created_at,
            confirmed_at,
            last_sign_in_at
        from auth.users
        where deleted_at is null
          and not is_anonymous
    ),
    active_lists as (
        select
            id,
            owner_id,
            created_at,
            updated_at
        from jsimplelist.lists
        where deleted_at is null
    ),
    active_items as (
        select
            i.created_at,
            i.updated_at,
            i.updated_by_user_id
        from jsimplelist.items i
        join active_lists l on l.id = i.list_id
        where i.deleted_at is null
    ),
    active_members as (
        select
            m.list_id,
            m.user_id
        from jsimplelist.list_members m
        join active_lists l on l.id = m.list_id
        where m.removed_at is null
    ),
    shared_lists as (
        select list_id
        from active_members
        group by list_id
        having count(*) > 1
    )
    select jsonb_build_object(
        'period_start', report_start,
        'period_end', report_end,
        'reporting_days', reporting_days,

        'registered_accounts', (
            select count(*)
            from active_accounts
        ),

        'confirmed_accounts', (
            select count(*)
            from active_accounts
            where confirmed_at is not null
        ),

        'new_registrations', (
            select count(*)
            from active_accounts
            where created_at >= report_start
              and created_at <= report_end
        ),

        'recent_sign_ins', (
            select count(*)
            from active_accounts
            where last_sign_in_at >= report_start
              and last_sign_in_at <= report_end
        ),

        'completed_profiles', (
            select count(*)
            from jsimplelist.profiles p
            join active_accounts a on a.id = p.user_id
        ),

        'online_list_owners', (
            select count(distinct owner_id)
            from active_lists
        ),

        'online_lists', (
            select count(*)
            from active_lists
        ),

        'shared_lists', (
            select count(*)
            from shared_lists
        ),

        'online_list_participants', (
            select count(distinct user_id)
            from active_members
        ),

        'online_items', (
            select count(*)
            from active_items
        ),

        'new_lists', (
            select count(*)
            from active_lists
            where created_at >= report_start
              and created_at <= report_end
        ),

        'recently_updated_lists', (
            select count(*)
            from active_lists
            where updated_at >= report_start
              and updated_at <= report_end
        ),

        'new_items', (
            select count(*)
            from active_items
            where created_at >= report_start
              and created_at <= report_end
        ),

        'recently_updated_items', (
            select count(*)
            from active_items
            where updated_at >= report_start
              and updated_at <= report_end
        ),

        'recent_item_contributors', (
            select count(distinct updated_by_user_id)
            from active_items
            where updated_at >= report_start
              and updated_at <= report_end
        ),

        'pending_invitations', (
            select count(*)
            from jsimplelist.list_invitations i
            join active_lists l on l.id = i.list_id
            where i.accepted_at is null
              and i.cancelled_at is null
              and i.expires_at > report_end
        )
    )
    into result;

    return result;
end;
$$;


revoke all
on function reporting.golistgo_adoption(integer)
from public, anon, authenticated;

grant execute
on function reporting.golistgo_adoption(integer)
to analytics_reporter;
