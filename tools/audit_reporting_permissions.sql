-- Effective PostgreSQL reporting permission audit.
-- Read-only inspection, compatible with PostgreSQL 17 and later.
-- Includes inherited and PUBLIC privileges.

with target as (
    select *
    from pg_roles
    where rolname = 'analytics_reporter'
),

schemas as (
    select
        n.oid,
        n.nspname,
        has_schema_privilege(t.oid, n.oid, 'USAGE') as can_use,
        has_schema_privilege(t.oid, n.oid, 'CREATE') as can_create
    from pg_namespace n
    cross join target t
),

findings as (

    select
        '01 Environment' as section,
        current_database()::text as object_name,
        jsonb_build_object(
            'server_version', current_setting('server_version'),
            'audit_user', current_user,
            'role_exists', exists (select 1 from target),
            'largeobject_compatibility',
                current_setting('lo_compat_privileges')
        ) as details

    union all

    select
        '02 Role attributes',
        t.rolname::text,
        to_jsonb(t) - 'rolpassword'
    from target t

    union all

    select
        '03 Role memberships',
        r.rolname::text,
        jsonb_build_object(
            'member', pg_has_role(t.oid, r.oid, 'MEMBER'),
            'inherited', pg_has_role(t.oid, r.oid, 'USAGE'),
            'can_set', pg_has_role(t.oid, r.oid, 'SET')
        )
    from pg_roles r
    cross join target t
    where r.oid <> t.oid
      and (
          pg_has_role(t.oid, r.oid, 'MEMBER')
          or pg_has_role(t.oid, r.oid, 'USAGE')
          or pg_has_role(t.oid, r.oid, 'SET')
      )

    union all

    select
        '04 Database privileges',
        d.datname::text,
        jsonb_build_object(
            'connect',
                has_database_privilege(t.oid, d.oid, 'CONNECT'),
            'create',
                has_database_privilege(t.oid, d.oid, 'CREATE'),
            'temporary',
                has_database_privilege(t.oid, d.oid, 'TEMPORARY'),
            'allows_connections', d.datallowconn
        )
    from pg_database d
    cross join target t

    union all

    select
        '05 Schema privileges',
        s.nspname::text,
        jsonb_build_object(
            'usage', s.can_use,
            'create', s.can_create
        )
    from schemas s
    where s.can_use or s.can_create

    union all

    select
        '06 Relation privileges',
        format('%I.%I', s.nspname, c.relname),
        jsonb_build_object(
            'kind', c.relkind,
            'schema_usage', s.can_use,
            'privilege', p.privilege
        )
    from pg_class c
    join schemas s on s.oid = c.relnamespace
    cross join target t
    cross join unnest(array[
        'SELECT', 'INSERT', 'UPDATE', 'DELETE',
        'TRUNCATE', 'REFERENCES', 'TRIGGER', 'MAINTAIN'
    ]) as p(privilege)
    where c.relkind in ('r', 'p', 'v', 'm', 'f')
      and has_table_privilege(t.oid, c.oid, p.privilege)
      and (
          s.nspname not in ('pg_catalog', 'information_schema')
          or p.privilege <> 'SELECT'
      )

    union all

    select
        '07 Column-only privileges',
        format('%I.%I.%I', s.nspname, c.relname, a.attname),
        jsonb_build_object(
            'schema_usage', s.can_use,
            'privilege', p.privilege
        )
    from pg_attribute a
    join pg_class c on c.oid = a.attrelid
    join schemas s on s.oid = c.relnamespace
    cross join target t
    cross join unnest(array[
        'SELECT', 'INSERT', 'UPDATE', 'REFERENCES'
    ]) as p(privilege)
    where c.relkind in ('r', 'p', 'v', 'm', 'f')
      and a.attnum > 0
      and not a.attisdropped
      and has_column_privilege(
          t.oid, c.oid, a.attnum, p.privilege
      )
      and not has_table_privilege(
          t.oid, c.oid, p.privilege
      )

    union all

    select
        '08 Sequence privileges',
        format('%I.%I', s.nspname, c.relname),
        jsonb_build_object(
            'schema_usage', s.can_use,
            'privilege', p.privilege
        )
    from pg_class c
    join schemas s on s.oid = c.relnamespace
    cross join target t
    cross join unnest(array[
        'USAGE', 'SELECT', 'UPDATE'
    ]) as p(privilege)
    where c.relkind = 'S'
      and has_sequence_privilege(t.oid, c.oid, p.privilege)

    union all

    select
        '09 Executable routines',
        format(
            '%I.%I(%s)',
            s.nspname,
            p.proname,
            pg_get_function_identity_arguments(p.oid)
        ),
        jsonb_build_object(
            'schema_usage', s.can_use,
            'owner', pg_get_userbyid(p.proowner),
            'security_definer', p.prosecdef,
            'volatility', p.provolatile,
            'configuration', p.proconfig,
            'kind', p.prokind
        )
    from pg_proc p
    join schemas s on s.oid = p.pronamespace
    cross join target t
    where has_function_privilege(t.oid, p.oid, 'EXECUTE')
      and (
          s.nspname not in ('pg_catalog', 'information_schema')
          or p.prosecdef
      )

    union all

    select
        '10 Foreign servers',
        s.srvname::text,
        jsonb_build_object('usage', true)
    from pg_foreign_server s
    cross join target t
    where has_server_privilege(t.oid, s.oid, 'USAGE')

    union all

    select
        '11 Foreign data wrappers',
        w.fdwname::text,
        jsonb_build_object('usage', true)
    from pg_foreign_data_wrapper w
    cross join target t
    where has_foreign_data_wrapper_privilege(
        t.oid, w.oid, 'USAGE'
    )

    union all

    select
        '12 Large object privileges',
        m.oid::text,
        jsonb_build_object(
            'owner', pg_get_userbyid(m.lomowner),
            'privilege', a.privilege_type,
            'granted_to',
                case
                    when a.grantee = 0 then 'PUBLIC'
                    else pg_get_userbyid(a.grantee)
                end,
            'grantable', a.is_grantable
        )
    from pg_largeobject_metadata m
    cross join target t
    cross join lateral aclexplode(
        coalesce(
            m.lomacl,
            acldefault('L', m.lomowner)
        )
    ) a
    where case
        when a.grantee = 0 then true
        else pg_has_role(t.oid, a.grantee, 'USAGE')
    end

    union all

    select
        '13 Owned objects',
        pg_describe_object(d.classid, d.objid, d.objsubid),
        jsonb_build_object(
            'dependency_type', d.deptype,
            'database_oid', d.dbid
        )
    from pg_shdepend d
    cross join target t
    where d.refclassid = 'pg_authid'::regclass
      and d.refobjid = t.oid
      and d.deptype = 'o'
      and (
          d.dbid = 0
          or d.dbid = (
              select oid
              from pg_database
              where datname = current_database()
          )
      )

    union all

    select
        '14 Tablespace privileges',
        s.spcname::text,
        jsonb_build_object('create', true)
    from pg_tablespace s
    cross join target t
    where has_tablespace_privilege(t.oid, s.oid, 'CREATE')

    union all

    select
        '15 Configuration privileges',
        p.parname::text,
        jsonb_build_object(
            'set',
                has_parameter_privilege(t.oid, p.parname, 'SET'),
            'alter_system',
                has_parameter_privilege(
                    t.oid, p.parname, 'ALTER SYSTEM'
                )
        )
    from pg_parameter_acl p
    cross join target t
    where has_parameter_privilege(t.oid, p.parname, 'SET')
       or has_parameter_privilege(
           t.oid, p.parname, 'ALTER SYSTEM'
       )

    union all

    select
        '16 Reporting function definition',
        format(
            '%I.%I(%s)',
            n.nspname,
            p.proname,
            pg_get_function_identity_arguments(p.oid)
        ),
        jsonb_build_object(
            'owner', pg_get_userbyid(p.proowner),
            'security_definer', p.prosecdef,
            'configuration', p.proconfig,
            'definition', pg_get_functiondef(p.oid)
        )
    from pg_proc p
    join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'reporting'
      and p.prokind in ('f', 'p')
)

select section, object_name, details
from findings
order by section, object_name, details::text;
