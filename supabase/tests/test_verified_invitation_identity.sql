-- Verify recipient authority independently of JWT email claims.
create temporary table identity_fixture (
    owner_id uuid, recipient_id uuid, old_list uuid, new_list uuid,
    decline_list uuid, old_invitation uuid, new_invitation uuid,
    decline_invitation uuid, old_email text, new_email text
);
insert into identity_fixture(owner_id,recipient_id,old_list,new_list,decline_list,old_email,new_email)
select gen_random_uuid(),gen_random_uuid(),gen_random_uuid(),gen_random_uuid(),gen_random_uuid(),
    gen_random_uuid()::text||'@example.invalid',gen_random_uuid()::text||'@example.invalid';
insert into auth.users(id,email,email_confirmed_at)
select owner_id,owner_id::text||'@example.invalid',now() from identity_fixture
union all select recipient_id,old_email,now() from identity_fixture;
grant select on identity_fixture to authenticated, anon;

do $$
declare f record;
begin
    select * into f from identity_fixture;
    perform set_config('request.jwt.claims',jsonb_build_object('sub',f.owner_id)::text,true);
    perform jsimplelist.create_online_list_atomic(f.old_list,'Old address','TODO',0,now(),now(),'[]'::jsonb,gen_random_uuid());
    perform jsimplelist.create_online_list_atomic(f.new_list,'Current address','TODO',1,now(),now(),'[]'::jsonb,gen_random_uuid());
    perform jsimplelist.create_online_list_atomic(f.decline_list,'Decline','TODO',2,now(),now(),'[]'::jsonb,gen_random_uuid());
    update identity_fixture set
        old_invitation=jsimplelist.test_create_invitation(f.old_list,f.old_email),
        new_invitation=jsimplelist.test_create_invitation(f.new_list,f.new_email),
        decline_invitation=jsimplelist.test_create_invitation(f.decline_list,f.new_email);
end;
$$;
update auth.users u set email=f.new_email,email_confirmed_at=null
from identity_fixture f where u.id=f.recipient_id;

set local role authenticated;
do $$
declare f record; operation text;
begin
    select * into f from identity_fixture;
    perform set_config('request.jwt.claims',jsonb_build_object('sub',f.recipient_id,'email',f.new_email)::text,true);
    if jsimplelist_private.current_verified_email() is not null then
        raise exception 'Unverified email returned';
    end if;
    if exists(select 1 from jsimplelist.list_invitations where id=f.new_invitation) then
        raise exception 'Unverified recipient passed RLS';
    end if;
    foreach operation in array array['get_my_pending_invitations','accept_list_invitation','decline_list_invitation','block_invitation_sender'] loop
        begin
            if operation='get_my_pending_invitations' then
                perform jsimplelist.get_my_pending_invitations();
            else
                execute format('select jsimplelist.%I($1)',operation) using f.new_invitation;
            end if;
            raise exception 'Unverified recipient authorised: %',operation using errcode='XX000';
        exception when raise_exception then
            if sqlerrm <> 'Verified email address required' then raise; end if;
        end;
    end loop;
    begin
        perform jsimplelist_private.verified_email(f.owner_id);
        raise exception 'Arbitrary private email lookup allowed';
    exception when insufficient_privilege then null;
    end;
end;
$$;
reset role;
update auth.users u set email_confirmed_at=now()
from identity_fixture f where u.id=f.recipient_id;

set local role authenticated;
do $$
declare f record; operation text;
begin
    select * into f from identity_fixture;
    -- The token still contains the former address.
    perform set_config('request.jwt.claims',jsonb_build_object('sub',f.recipient_id,'email',f.old_email)::text,true);
    if jsimplelist_private.current_verified_email() is distinct from f.new_email then
        raise exception 'Current verified identity not returned';
    end if;
    if exists(select 1 from jsimplelist.list_invitations where id=f.old_invitation)
       or exists(select 1 from jsimplelist.get_my_pending_invitations() where id=f.old_invitation) then
        raise exception 'Former email retains invitation visibility';
    end if;
    if not exists(select 1 from jsimplelist.list_invitations where id=f.new_invitation)
       or not exists(select 1 from jsimplelist.get_my_pending_invitations() where id=f.new_invitation) then
        raise exception 'Current email invitation not visible';
    end if;
    foreach operation in array array['accept_list_invitation','decline_list_invitation','block_invitation_sender'] loop
        begin
            execute format('select jsimplelist.%I($1)',operation) using f.old_invitation;
            raise exception 'Former email authorised: %',operation using errcode='XX000';
        exception when raise_exception then
            if sqlerrm <> (case when operation='block_invitation_sender' then 'Invitation not found or access denied' else 'Invitation not found or no longer active' end) then raise; end if;
        end;
    end loop;
    if jsimplelist.accept_list_invitation(f.new_invitation) is distinct from f.new_list then
        raise exception 'Current email acceptance failed';
    end if;
    if not jsimplelist_private.is_active_list_member(f.new_list) then
        raise exception 'Current email membership missing';
    end if;
    if jsimplelist.decline_list_invitation(f.decline_invitation) is distinct from f.decline_list then
        raise exception 'Current email decline failed';
    end if;
    -- Blocking from an historical invitation remains supported.
    perform jsimplelist.block_invitation_sender(f.decline_invitation);
    if not exists(select 1 from jsimplelist.get_my_invitation_blocks() where sender_id=f.owner_id) then
        raise exception 'Current email blocking failed';
    end if;
    if not jsimplelist_private.is_active_list_member(f.new_list) then
        raise exception 'Blocking removed existing membership';
    end if;
end;
$$;
reset role;

do $$
begin
    if has_function_privilege('anon','jsimplelist_private.current_verified_email()','EXECUTE')
       or has_function_privilege('authenticated','jsimplelist_private.verified_email(uuid)','EXECUTE')
       or has_function_privilege('anon','jsimplelist_private.verified_email(uuid)','EXECUTE')
       or has_function_privilege('service_role','jsimplelist_private.verified_email(uuid)','EXECUTE') then
        raise exception 'Unexpected identity helper privileges';
    end if;
    raise notice 'PASS: verified invitation identity and stale JWT isolation';
end;
$$;
drop table identity_fixture;
