-- Centralise unread correspondence detection and expose inbox counts.

create function jsimplelist_private.support_thread_unread(
    p_thread_id uuid,
    p_actor_id uuid,
    p_staff_view boolean
)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (
        select 1
        from jsimplelist_private.support_messages m
        where m.thread_id = p_thread_id
          and m.from_support <> p_staff_view
          and m.sender_id is distinct from p_actor_id
          and not exists (
              select 1
              from jsimplelist_private.support_message_reads r
              where r.message_id = m.id
                and r.user_id = p_actor_id
          )
    );
$$;

revoke all on function
    jsimplelist_private.support_thread_unread(uuid, uuid, boolean)
from public, anon, authenticated, service_role;


-- Preserve the existing inbox response and access controls.

create or replace function jsimplelist.get_support_threads(
    p_staff_view boolean default false
)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    actor_id uuid :=
        jsimplelist_private.require_support_identity();
begin
    if p_staff_view is null then
        raise exception 'Invalid support view';
    end if;

    if p_staff_view
       and not jsimplelist_private.is_support_staff(actor_id) then
        raise exception 'Support administration access required';
    end if;

    return coalesce((
        select jsonb_agg(
            jsonb_build_object(
                'id', t.id,
                'subject', t.subject,
                'created_at', t.created_at,
                'updated_at', t.updated_at,
                'closed_at', t.closed_at,
                'latest_message', m.body,
                'latest_from_support', m.from_support,
                'unread',
                jsimplelist_private.support_thread_unread(
                    t.id,
                    actor_id,
                    p_staff_view
                )
            )
            ||
            case when p_staff_view then
                jsonb_build_object(
                    'owner_id', t.owner_id,
                    'owner_email', u.email,
                    'owner_display_name', p.display_name,
                    'owner_restricted', exists (
                        select 1
                        from jsimplelist_private.support_restrictions r
                        where r.user_id = t.owner_id
                    )
                )
            else '{}'::jsonb end
            order by t.updated_at desc, t.id
        )
        from jsimplelist_private.support_threads t
        join auth.users u on u.id = t.owner_id
        left join jsimplelist.profiles p
            on p.user_id = t.owner_id
        left join lateral (
            select sm.body, sm.from_support
            from jsimplelist_private.support_messages sm
            where sm.thread_id = t.id
            order by sm.created_at desc, sm.id desc
            limit 1
        ) m on true
        where p_staff_view or t.owner_id = actor_id
    ), '[]'::jsonb);
end;
$$;


-- Return counts without retrieving correspondence content.

create function jsimplelist.get_support_unread_counts()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    actor_id uuid :=
        jsimplelist_private.require_support_identity();
    personal_count bigint;
    staff_count bigint := 0;
begin
    select count(*)
    into personal_count
    from jsimplelist_private.support_threads t
    where t.owner_id = actor_id
      and jsimplelist_private.support_thread_unread(
          t.id,
          actor_id,
          false
      );

    if jsimplelist_private.is_support_staff(actor_id) then
        select count(*)
        into staff_count
        from jsimplelist_private.support_threads t
        where jsimplelist_private.support_thread_unread(
            t.id,
            actor_id,
            true
        );
    end if;

    return jsonb_build_object(
        'personal', personal_count,
        'staff', staff_count
    );
end;
$$;

revoke all on function
    jsimplelist.get_support_unread_counts()
from public, anon, authenticated, service_role;

grant execute on function
    jsimplelist.get_support_unread_counts()
to authenticated;