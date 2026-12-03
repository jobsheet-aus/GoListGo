do $$
declare
    owner_id uuid := gen_random_uuid();
    member_id uuid := gen_random_uuid();
    first_list uuid := gen_random_uuid();
    second_list uuid := gen_random_uuid();
    third_list uuid := gen_random_uuid();
    private_list uuid := gen_random_uuid();
    invitation_id uuid;
    original_order uuid[];
    desired_order uuid[];
    actual_order uuid[];
    member_order jsonb;
    result jsonb;
begin
    insert into auth.users (id, email, email_confirmed_at)
    values
        (owner_id, owner_id::text || '@example.invalid', now()),
        (member_id, member_id::text || '@example.invalid', now());

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', owner_id,
            'email', owner_id::text || '@example.invalid'
        )::text,
        true
    );

    perform jsimplelist.create_online_list_atomic(
        first_list, 'First', 'TODO',
        10, now(), now(), '[]'::jsonb, gen_random_uuid()
    );

    perform jsimplelist.create_online_list_atomic(
        second_list, 'Second', 'SHOPPING',
        20, now(), now(), '[]'::jsonb, gen_random_uuid()
    );

    perform jsimplelist.create_online_list_atomic(
        third_list, 'Third', 'DISCUSSION',
        30, now(), now(), '[]'::jsonb, gen_random_uuid()
    );

    invitation_id := jsimplelist.test_create_invitation(
        second_list,
        member_id::text || '@example.invalid'
    );

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', member_id,
            'email', member_id::text || '@example.invalid'
        )::text,
        true
    );

    perform jsimplelist.accept_list_invitation(invitation_id);

    perform jsimplelist.create_online_list_atomic(
        private_list, 'Private', 'TODO',
        10, now(), now(), '[]'::jsonb, gen_random_uuid()
    );

    member_order := jsimplelist.get_my_online_lists();

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', owner_id,
            'email', owner_id::text || '@example.invalid'
        )::text,
        true
    );

    original_order := array[first_list, second_list, third_list];
    desired_order := array[third_list, first_list, second_list];

    result := jsimplelist.reorder_my_online_lists(
        original_order, desired_order
    );

    if result->>'status' is distinct from 'applied' then
        raise exception 'Valid rearrangement was not applied';
    end if;

    select array_agg(
        (entry.value->>'id')::uuid
        order by entry.ordinality
    )
    into actual_order
    from jsonb_array_elements(
        jsimplelist.get_my_online_lists()
    ) with ordinality as entry(value, ordinality);

    if actual_order is distinct from desired_order then
        raise exception 'Saved order is incorrect';
    end if;

    raise notice 'PASS: valid personal rearrangement';

    result := jsimplelist.reorder_my_online_lists(
        original_order, original_order
    );

    if result->>'status' is distinct from 'conflict' then
        raise exception 'Outdated ordering was not rejected';
    end if;

    raise notice 'PASS: stale ordering conflict';

    begin
        perform jsimplelist.reorder_my_online_lists(
            desired_order,
            array[first_list, second_list, private_list]
        );

        raise exception 'Foreign list was accepted';
    exception
        when raise_exception then
            if sqlerrm <> 'Invalid list order' then
                raise;
            end if;
    end;

    raise notice 'PASS: foreign list rejected';

    begin
        perform jsimplelist.reorder_my_online_lists(
            desired_order,
            array[first_list, first_list, second_list]
        );

        raise exception 'Duplicate list was accepted';
    exception
        when raise_exception then
            if sqlerrm <> 'Invalid list order' then
                raise;
            end if;
    end;

    raise notice 'PASS: duplicate list rejected';

    begin
        perform jsimplelist.reorder_my_online_lists(
            desired_order,
            array[first_list, second_list]
        );

        raise exception 'Incomplete list order was accepted';
    exception
        when raise_exception then
            if sqlerrm <> 'Invalid list order' then
                raise;
            end if;
    end;

    raise notice 'PASS: incomplete ordering rejected';

    select array_agg(
        (entry.value->>'id')::uuid
        order by entry.ordinality
    )
    into actual_order
    from jsonb_array_elements(
        jsimplelist.get_my_online_lists()
    ) with ordinality as entry(value, ordinality);

    if actual_order is distinct from desired_order then
        raise exception 'Rejected requests altered saved positions';
    end if;

    raise notice 'PASS: rejected requests preserve ordering';

    perform set_config(
        'request.jwt.claims',
        jsonb_build_object(
            'sub', member_id,
            'email', member_id::text || '@example.invalid'
        )::text,
        true
    );

    if jsimplelist.get_my_online_lists()
        is distinct from member_order then
        raise exception 'Owner reorder affected another member';
    end if;

    raise notice 'PASS: shared list positions are personal';

    select array_agg(
        (entry.value->>'id')::uuid
        order by entry.ordinality
    )
    into original_order
    from jsonb_array_elements(
        member_order
    ) with ordinality as entry(value, ordinality);

    perform jsimplelist.leave_online_list(second_list);

    result := jsimplelist.reorder_my_online_lists(
        original_order, original_order
    );

    if result->>'status' is distinct from 'conflict' then
        raise exception 'Withdrawn membership was not detected';
    end if;

    raise notice 'PASS: membership change detected';

    perform set_config('request.jwt.claims', '{}', true);

    begin
        perform jsimplelist.reorder_my_online_lists(
            '{}'::uuid[],
            '{}'::uuid[]
        );

        raise exception 'Unauthenticated reorder was accepted';
    exception
        when raise_exception then
            if sqlerrm <> 'Authentication required' then
                raise;
            end if;
    end;

    raise notice 'PASS: authentication required';

    if has_function_privilege(
        'anon',
        'jsimplelist.reorder_my_online_lists(uuid[],uuid[])',
        'EXECUTE'
    ) then
        raise exception 'Anonymous role has reorder permission';
    end if;

    raise notice 'PASS: anonymous execution denied';
end;
$$;