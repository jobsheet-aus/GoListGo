-- The local runner provides a recording stub for realtime.send.
create temporary table access_notification_fixture(owner_id uuid, member_id uuid, list_id uuid);
insert into access_notification_fixture values (gen_random_uuid(), gen_random_uuid(), gen_random_uuid());
grant select on access_notification_fixture to authenticated;

do $$
declare
    f access_notification_fixture%rowtype;
    invitation_id uuid;
    owner_topic text;
    member_topic text;
    previous_count bigint;
begin
    select * into f from access_notification_fixture;
    owner_topic := 'jsimplelist:account:' || f.owner_id::text;
    member_topic := 'jsimplelist:account:' || f.member_id::text;
    insert into auth.users(id,email,email_confirmed_at) values
        (f.owner_id, f.owner_id::text || '@example.invalid',now()),
        (f.member_id, f.member_id::text || '@example.invalid',now());
    perform set_config('request.jwt.claims', jsonb_build_object('sub',f.owner_id,'email',f.owner_id::text||'@example.invalid')::text,true);
    perform jsimplelist.create_online_list_atomic(f.list_id,'Access notifications','TODO',0,now(),now(),'[]'::jsonb,gen_random_uuid());
    if not exists(select 1 from realtime.messages where topic=owner_topic and event='access_changed') then
        raise exception 'Owner creation did not emit account invalidation';
    end if;
    invitation_id := jsimplelist.test_create_invitation(f.list_id,f.member_id::text||'@example.invalid');
    perform set_config('request.jwt.claims', jsonb_build_object('sub',f.member_id,'email',f.member_id::text||'@example.invalid')::text,true);
    perform jsimplelist.accept_list_invitation(invitation_id);
    select count(*) into previous_count from realtime.messages where topic=member_topic and event='access_changed';
    if previous_count = 0 then raise exception 'Acceptance did not emit account invalidation'; end if;
    perform set_config('request.jwt.claims', jsonb_build_object('sub',f.owner_id,'email',f.owner_id::text||'@example.invalid')::text,true);
    perform jsimplelist.remove_list_member(f.list_id,f.member_id);
    if (select count(*) from realtime.messages where topic=member_topic and event='access_changed') <> previous_count+1 then
        raise exception 'Removal did not emit exactly one account invalidation';
    end if;
    perform jsimplelist.remove_list_member(f.list_id,f.member_id);
    if (select count(*) from realtime.messages where topic=member_topic and event='access_changed') <> previous_count+1 then
        raise exception 'Removal retry emitted an unnecessary invalidation';
    end if;
    select count(*) into previous_count
    from realtime.messages
    where topic=member_topic and event='access_changed';

    invitation_id := jsimplelist.test_create_invitation(
        f.list_id,f.member_id::text||'@example.invalid'
    );

    if (select count(*) from realtime.messages
        where topic=member_topic and event='access_changed') <= previous_count then
        raise exception 'Invitation creation did not notify recipient';
    end if;

    select count(*) into previous_count
    from realtime.messages
    where topic=member_topic and event='access_changed';

    perform set_config('request.jwt.claims', jsonb_build_object('sub',f.member_id,'email',f.member_id::text||'@example.invalid')::text,true);
    perform jsimplelist.accept_list_invitation(invitation_id);

    if (select count(*) from realtime.messages
        where topic=member_topic and event='access_changed') <= previous_count then
        raise exception 'Reactivation did not emit account invalidation';
    end if;

    select count(*) into previous_count
    from realtime.messages
    where topic=member_topic and event='access_changed';

    perform set_config('request.jwt.claims', jsonb_build_object('sub',f.owner_id,'email',f.owner_id::text||'@example.invalid')::text,true);
    perform jsimplelist.delete_online_list(f.list_id,gen_random_uuid());

    if (select count(*) from realtime.messages
        where topic=member_topic and event='access_changed') <= previous_count then
        raise exception 'List deletion did not invalidate member access';
    end if;
    if exists(select 1 from realtime.messages where topic in (owner_topic,member_topic) and event='access_changed' and (payload is distinct from '{}'::jsonb or private is distinct from true)) then
        raise exception 'Account event contained data or was not private';
    end if;
    if has_function_privilege('authenticated','jsimplelist_private.notify_account_access_change(uuid)','EXECUTE') then
        raise exception 'Client can directly send account notifications';
    end if;
end;
$$;

-- The production Realtime service supplies the requested channel via realtime.topic().
-- The local stub needs SELECT permission to exercise the channel policy.
grant select on realtime.messages to authenticated;
set local role authenticated;
do $$
declare f access_notification_fixture%rowtype;
begin
    select * into f from access_notification_fixture;
    perform set_config('request.jwt.claims',jsonb_build_object('sub',f.member_id)::text,true);
    perform set_config('realtime.topic','jsimplelist:account:'||f.member_id::text,true);
    if not exists(select 1 from realtime.messages where topic='jsimplelist:account:'||f.member_id::text and event='access_changed') then
        raise exception 'Account cannot subscribe to its own notification channel';
    end if;
    perform set_config('realtime.topic','jsimplelist:account:'||f.owner_id::text,true);
    if exists(select 1 from realtime.messages where topic='jsimplelist:account:'||f.owner_id::text and event='access_changed') then
        raise exception 'Account can subscribe to another account channel';
    end if;
end;
$$;
reset role;
revoke select on realtime.messages from authenticated;
