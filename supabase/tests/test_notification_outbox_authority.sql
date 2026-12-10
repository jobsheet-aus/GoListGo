do $$
declare
    role_name text;
    privilege_name text;
begin

    foreach role_name in array array[
        'anon',
        'authenticated',
        'service_role'
    ]
    loop
        foreach privilege_name in array array[
            'INSERT',
            'UPDATE',
            'DELETE',
            'TRUNCATE'
        ]
        loop
            if has_table_privilege(
                role_name,
                'jsimplelist.push_outbox',
                privilege_name
            ) then
                raise exception
                    'Direct outbox access remains: % %',
                    role_name,
                    privilege_name;
            end if;
        end loop;
    end loop;

    raise notice
        'PASS: direct notification outbox writes prohibited';

    foreach privilege_name in array array[
        'jsimplelist.claim_notification_delivery()',
        'jsimplelist.validate_notification_delivery(uuid,uuid)',
        'jsimplelist.prepare_notification_email(uuid,uuid)',
        'jsimplelist.finish_notification_delivery(uuid,uuid,text,text,text)'
    ]
    loop

        if not has_function_privilege(
            'service_role',
            privilege_name,
            'EXECUTE'
        ) then
            raise exception
                'Missing worker RPC permission: %',
                privilege_name;
        end if;

        if has_function_privilege(
            'authenticated',
            privilege_name,
            'EXECUTE'
        ) or has_function_privilege(
            'anon',
            privilege_name,
            'EXECUTE'
        ) then
            raise exception
                'Exposed worker RPC: %',
                privilege_name;
        end if;

    end loop;

    raise notice
        'PASS: exclusive notification worker RPC authority';

end;
$$;
