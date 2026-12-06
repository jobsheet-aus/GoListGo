-- Application adoption reporting regression tests.
-- Transaction management belongs to the database test harness.

savepoint adoption_fixtures;

do $$
declare
    report_time timestamptz := now();

    user_a uuid := gen_random_uuid();
    user_b uuid := gen_random_uuid();
    user_c uuid := gen_random_uuid();
    deleted_user uuid := gen_random_uuid();
    anonymous_user uuid := gen_random_uuid();

    list_a uuid := gen_random_uuid();
    list_b uuid := gen_random_uuid();
    list_c uuid := gen_random_uuid();
    deleted_list uuid := gen_random_uuid();

    baseline jsonb := '{}'::jsonb;
    report jsonb;
    previous_report jsonb;
    expected record;
    reporting_days integer;
    actual_delta bigint;
begin
    -- Capture existing statistics before introducing fixtures.

    foreach reporting_days in array array[1, 7, 30]
    loop
        baseline := baseline || jsonb_build_object(
            reporting_days::text,
            reporting.golistgo_adoption(reporting_days)
        );
    end loop;

    -- Explicitly remove authenticated attribution context.
    perform set_config('request.jwt.claims', '{}', true);
    perform set_config('request.jwt.claim.sub', '', true);

    -- Three ordinary accounts, one deleted and one anonymous.

    insert into auth.users (
        id,
        email,
        created_at,
        confirmed_at,
        email_confirmed_at,
        last_sign_in_at,
        deleted_at,
        is_anonymous
    )
    values
        (
            user_a, user_a || '@example.invalid',
            report_time - interval '12 hours',
            report_time - interval '12 hours',
            report_time - interval '12 hours',
            report_time - interval '1 hour',
            null, false
        ),
        (
            user_b, user_b || '@example.invalid',
            report_time - interval '15 days',
            report_time - interval '15 days',
            report_time - interval '15 days',
            report_time - interval '3 days',
            null, false
        ),
        (
            user_c, user_c || '@example.invalid',
            report_time - interval '40 days',
            null, null, null, null, false
        ),
        (
            deleted_user, deleted_user || '@example.invalid',
            report_time - interval '12 hours',
            report_time - interval '12 hours',
            report_time - interval '12 hours',
            report_time - interval '2 hours',
            report_time - interval '1 hour',
            false
        ),
        (
            anonymous_user, null,
            report_time - interval '12 hours',
            report_time - interval '12 hours',
            null,
            report_time - interval '1 hour',
            null, true
        );

    insert into jsimplelist.profiles (
        user_id, display_name
    )
    values
        (user_a, 'Reporting fixture A'),
        (user_b, 'Reporting fixture B'),
        (deleted_user, 'Deleted reporting fixture'),
        (anonymous_user, 'Anonymous reporting fixture');

    -- Three current lists across two distinct owners,
    -- plus a deleted list belonging to a third account.

    insert into jsimplelist.lists (
        id, owner_id, name, kind,
        created_at, updated_at, deleted_at
    )
    values
        (
            list_a, user_a, 'Recent list', 'TODO',
            report_time - interval '12 hours',
            report_time - interval '12 hours',
            null
        ),
        (
            list_b, user_a, 'Updated list', 'SHOPPING',
            report_time - interval '3 days',
            report_time - interval '6 hours',
            null
        ),
        (
            list_c, user_b, 'Older list', 'TODO',
            report_time - interval '15 days',
            report_time - interval '3 days',
            null
        ),
        (
            deleted_list, user_c, 'Deleted list', 'TODO',
            report_time - interval '12 hours',
            report_time - interval '1 hour',
            report_time - interval '1 hour'
        );

    -- One shared list, duplicate participation across lists,
    -- a removed member and membership of a deleted list.

    insert into jsimplelist.list_members (
        list_id, user_id, role, position,
        joined_at, removed_at
    )
    values
        (
            list_a, user_a, 'owner', 0,
            report_time - interval '12 hours', null
        ),
        (
            list_a, user_b, 'member', 0,
            report_time - interval '6 hours', null
        ),
        (
            list_b, user_a, 'owner', 10,
            report_time - interval '3 days', null
        ),
        (
            list_b, user_c, 'member', 0,
            report_time - interval '2 days',
            report_time - interval '1 day'
        ),
        (
            list_c, user_b, 'owner', 10,
            report_time - interval '15 days', null
        ),
        (
            deleted_list, user_c, 'owner', 10,
            report_time - interval '12 hours', null
        );

    -- Four current items, a deleted item and an item
    -- belonging to a deleted list.
    --
    -- Two recent items share the same latest contributor.
    -- One older item has no retained contributor attribution.

    insert into jsimplelist.items (
        id, list_id, description,
        completed, position,
        created_at, updated_at, deleted_at,
        created_by_user_id, updated_by_user_id
    )
    values
        (
            gen_random_uuid(), list_a, 'Recent item',
            false, 0,
            report_time - interval '6 hours',
            report_time - interval '6 hours',
            null, user_a, user_a
        ),
        (
            gen_random_uuid(), list_b, 'Updated item',
            false, 0,
            report_time - interval '3 days',
            report_time - interval '2 hours',
            null, user_a, user_a
        ),
        (
            gen_random_uuid(), list_c, 'Older updated item',
            false, 0,
            report_time - interval '15 days',
            report_time - interval '3 days',
            null, user_b, user_b
        ),
        (
            gen_random_uuid(), list_c, 'Unattributed item',
            false, 10,
            report_time - interval '15 days',
            report_time - interval '15 days',
            null, null, null
        ),
        (
            gen_random_uuid(), list_a, 'Deleted item',
            false, 10,
            report_time - interval '4 hours',
            report_time - interval '1 hour',
            report_time - interval '1 hour',
            user_b, user_b
        ),
        (
            gen_random_uuid(), deleted_list, 'Deleted list item',
            false, 0,
            report_time - interval '6 hours',
            report_time - interval '2 hours',
            null, user_c, user_c
        );

    -- One genuinely pending invitation.
    -- Expired, accepted, cancelled and deleted-list
    -- invitations must not contribute to the pending total.

    insert into jsimplelist.list_invitations (
        list_id, invited_email, invited_by,
        created_at, expires_at,
        accepted_at, cancelled_at
    )
    values
        (
            list_a, gen_random_uuid() || '@example.invalid',
            user_a,
            report_time - interval '6 hours',
            report_time + interval '6 days',
            null, null
        ),
        (
            list_c, gen_random_uuid() || '@example.invalid',
            user_b,
            report_time - interval '10 days',
            report_time - interval '3 days',
            null, null
        ),
        (
            list_a, gen_random_uuid() || '@example.invalid',
            user_a,
            report_time - interval '10 hours',
            report_time + interval '6 days',
            report_time - interval '6 hours',
            null
        ),
        (
            list_b, gen_random_uuid() || '@example.invalid',
            user_a,
            report_time - interval '2 days',
            report_time + interval '5 days',
            null,
            report_time - interval '1 day'
        ),
        (
            deleted_list,
            gen_random_uuid() || '@example.invalid',
            user_c,
            report_time - interval '6 hours',
            report_time + interval '6 days',
            null, null
        );

    -- Expected changes attributable solely to these fixtures.
    -- These are fixture expectations, not production counts.

    foreach reporting_days in array array[1, 7, 30]
    loop
        report := reporting.golistgo_adoption(reporting_days);
        previous_report := baseline -> reporting_days::text;

        for expected in
            select *
            from (
                values
                    ('registered_accounts',       3, 3, 3),
                    ('confirmed_accounts',        2, 2, 2),
                    ('new_registrations',          1, 1, 2),
                    ('recent_sign_ins',            1, 2, 2),
                    ('completed_profiles',         2, 2, 2),
                    ('online_list_owners',         2, 2, 2),
                    ('online_lists',               3, 3, 3),
                    ('shared_lists',               1, 1, 1),
                    ('online_list_participants',   2, 2, 2),
                    ('online_items',               4, 4, 4),
                    ('new_lists',                  1, 2, 3),
                    ('recently_updated_lists',     2, 3, 3),
                    ('new_items',                  1, 2, 4),
                    ('recently_updated_items',     2, 3, 4),
                    ('recent_item_contributors',   1, 2, 2),
                    ('pending_invitations',        1, 1, 1)
            ) as metrics(
                metric_name,
                expected_1d,
                expected_7d,
                expected_30d
            )
        loop
            actual_delta :=
                (report ->> expected.metric_name)::bigint
                -
                (previous_report ->> expected.metric_name)::bigint;

            if actual_delta is distinct from
                (case reporting_days
                    when 1 then expected.expected_1d
                    when 7 then expected.expected_7d
                    when 30 then expected.expected_30d
                end)
            then
                raise exception
                    'Incorrect adoption metric % for % days: delta %',
                    expected.metric_name,
                    reporting_days,
                    actual_delta;
            end if;
        end loop;

        if (report ->> 'reporting_days')::integer
            is distinct from reporting_days
        then
            raise exception 'Incorrect reporting interval';
        end if;

        if (report ->> 'period_end')::timestamptz
            is distinct from report_time
        then
            raise exception 'Incorrect reporting end';
        end if;

        if (report ->> 'period_end')::timestamptz
            - (report ->> 'period_start')::timestamptz
            is distinct from reporting_days * interval '24 hours'
        then
            raise exception 'Incorrect reporting window';
        end if;

        raise notice 'PASS: adoption metrics for % days',
            reporting_days;
    end loop;
end;
$$;

-- Remove all fixtures and associated trigger-generated data
-- without interfering with the harness-managed transaction.

rollback to savepoint adoption_fixtures;
release savepoint adoption_fixtures;


-- Verify effective permissions within the local test database.

do $$
declare
    relation_record record;
    application_role text;
begin
    if not exists (
        select 1
        from pg_roles
        where rolname = 'analytics_reporter'
          and not rolcanlogin
          and not rolsuper
          and not rolcreatedb
          and not rolcreaterole
          and not rolinherit
          and not rolreplication
          and not rolbypassrls
    ) then
        raise exception 'Unsafe reporting role attributes';
    end if;

    if not has_schema_privilege(
        'analytics_reporter', 'reporting', 'USAGE'
    ) or has_schema_privilege(
        'analytics_reporter', 'reporting', 'CREATE'
    ) then
        raise exception 'Incorrect reporting schema privileges';
    end if;

    if not has_function_privilege(
        'analytics_reporter',
        'reporting.golistgo_adoption(integer)',
        'EXECUTE'
    ) then
        raise exception 'Reporting function unavailable';
    end if;

    foreach application_role in array array[
        'anon', 'authenticated'
    ]
    loop
        if has_schema_privilege(
            application_role, 'reporting', 'USAGE, CREATE'
        ) or has_function_privilege(
            application_role,
            'reporting.golistgo_adoption(integer)',
            'EXECUTE'
        ) then
            raise exception
                'Unauthorised reporting access: %',
                application_role;
        end if;
    end loop;

    -- Discover protected relations dynamically.

    for relation_record in
        select c.oid, n.nspname, c.relname
        from pg_class c
        join pg_namespace n on n.oid = c.relnamespace
        where n.nspname in (
            'auth',
            'jsimplelist',
            'jsimplelist_private'
        )
        and c.relkind in ('r', 'p', 'v', 'm', 'f')
    loop
        if has_table_privilege(
            'analytics_reporter',
            relation_record.oid,
            'SELECT, INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER'
        ) or has_any_column_privilege(
            'analytics_reporter',
            relation_record.oid,
            'SELECT, INSERT, UPDATE, REFERENCES'
        ) then
            raise exception
                'Reporter has excessive privileges on %.%',
                relation_record.nspname,
                relation_record.relname;
        end if;
    end loop;

    raise notice 'PASS: reporting role and application permissions';
end;
$$;


-- Execute reporting using the actual restricted role.

set local role analytics_reporter;

do $$
declare
    report jsonb;
    invalid_days integer;
begin
    report := reporting.golistgo_adoption(1);

    if (report ->> 'reporting_days')::integer
        is distinct from 1
    then
        raise exception 'Restricted reporting request failed';
    end if;

    foreach invalid_days in array array[null::integer, 0, -1]
    loop
        begin
            perform reporting.golistgo_adoption(invalid_days);
            raise exception 'Invalid reporting interval accepted';
        exception
            when raise_exception then
                if sqlerrm <> 'Reporting days must be positive' then
                    raise;
                end if;
        end;
    end loop;

    raise notice 'PASS: restricted reporting execution';
    raise notice 'PASS: invalid reporting intervals rejected';
end;
$$;

reset role;
