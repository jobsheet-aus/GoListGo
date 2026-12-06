do $$
declare
    role_name text;
begin
    foreach role_name in array array['anon', 'authenticated']
    loop
        if has_function_privilege(
            role_name,
            'jsimplelist.get_adoption_report(integer)',
            'EXECUTE'
        ) then
            raise exception
                'Unauthorised adoption RPC access: %',
                role_name;
        end if;
    end loop;

    if not has_function_privilege(
        'service_role',
        'jsimplelist.get_adoption_report(integer)',
        'EXECUTE'
    ) then
        raise exception
            'Service role cannot execute adoption RPC';
    end if;

    if has_function_privilege(
        'analytics_reporter',
        'jsimplelist.get_adoption_report(integer)',
        'EXECUTE'
    ) then
        raise exception
            'Unexpected reporting RPC permission';
    end if;

    if exists (
        select 1
        from pg_roles
        where rolname = 'analytics_reporter'
          and rolcanlogin
    ) then
        raise exception
            'Direct reporting login must remain disabled';
    end if;

    if jsimplelist.get_adoption_report(7)
        is distinct from reporting.golistgo_adoption(7)
    then
        raise exception
            'Reporting RPC differs from authoritative function';
    end if;

    raise notice 'PASS: adoption RPC authority and equivalence';
end;
$$;

set local role service_role;

do $$
declare
    report jsonb;
    days integer;
begin
    foreach days in array array[1, 7, 30]
    loop
        report := jsimplelist.get_adoption_report(days);

        if jsonb_typeof(report) is distinct from 'object'
           or (report ->> 'reporting_days')::integer
                is distinct from days
        then
            raise exception
                'Invalid adoption RPC response';
        end if;
    end loop;

    raise notice 'PASS: service role adoption RPC execution';

    begin
        perform jsimplelist.get_adoption_report(0);

        raise exception
            'Invalid reporting interval was accepted';
    exception
        when raise_exception then
            if sqlerrm <> 'Reporting days must be positive' then
                raise;
            end if;
    end;

    raise notice 'PASS: adoption RPC interval validation';
end;
$$;

reset role;
