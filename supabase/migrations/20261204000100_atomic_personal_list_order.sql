create function jsimplelist.reorder_my_online_lists(
    expected_order uuid[],
    desired_order uuid[]
)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    caller_id uuid := auth.uid();
    current_order uuid[];
begin
    if caller_id is null then
        raise exception 'Authentication required';
    end if;

    if expected_order is null or desired_order is null then
        raise exception 'Invalid list order';
    end if;

    -- Serialize rearrangements of the caller's existing memberships.
    perform 1
    from jsimplelist.list_members lm
    where lm.user_id = caller_id
      and lm.removed_at is null
    order by lm.list_id
    for update;

    -- Use the existing discovery function as the authoritative
    -- source of accessible lists and their current order.
    select coalesce(
        array_agg(
            (entry.value ->> 'id')::uuid
            order by entry.ordinality
        ),
        '{}'::uuid[]
    )
    into current_order
    from jsonb_array_elements(
        jsimplelist.get_my_online_lists()
    ) with ordinality as entry(value, ordinality);

    if current_order is distinct from expected_order then
        return jsonb_build_object('status', 'conflict');
    end if;

    if cardinality(desired_order) <> cardinality(current_order)
       or not (desired_order @> current_order)
       or not (current_order @> desired_order) then
        raise exception 'Invalid list order';
    end if;

    update jsimplelist.list_members lm
    set position = (desired.ordinality * 10)::integer
    from unnest(desired_order)
        with ordinality as desired(list_id, ordinality)
    where lm.list_id = desired.list_id
      and lm.user_id = caller_id
      and lm.removed_at is null
      and lm.position is distinct from
          (desired.ordinality * 10)::integer;

    return jsonb_build_object('status', 'applied');
end;
$$;

revoke all
on function jsimplelist.reorder_my_online_lists(uuid[], uuid[])
from public, anon, authenticated;

grant execute
on function jsimplelist.reorder_my_online_lists(uuid[], uuid[])
to authenticated;