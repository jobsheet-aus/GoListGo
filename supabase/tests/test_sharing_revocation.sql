do $$
declare
    owner_id uuid := gen_random_uuid();
    member_id uuid := gen_random_uuid();
    outsider_id uuid := gen_random_uuid();
    list_id uuid := gen_random_uuid();
    other_list_id uuid := gen_random_uuid();
    invite_id uuid;
    other_invite_id uuid;
    member_email text := member_id::text || '@example.invalid';
    owner_email text := owner_id::text || '@example.invalid';
    outsider_email text := outsider_id::text || '@example.invalid';
begin
    insert into auth.users(id,email,email_confirmed_at) values (owner_id,owner_email,now()),(member_id,member_email,now()),(outsider_id,outsider_email,now());
    perform set_config('request.jwt.claims',jsonb_build_object('sub',owner_id,'email',owner_email)::text,true);
    perform jsimplelist.create_online_list_atomic(list_id,'Revocation test','TODO',0,now(),now(),'[]'::jsonb,gen_random_uuid());
    perform jsimplelist.create_online_list_atomic(other_list_id,'Other list','TODO',1,now(),now(),'[]'::jsonb,gen_random_uuid());
    invite_id := jsimplelist.replace_list_invitation(list_id,member_email);
    other_invite_id := jsimplelist.replace_list_invitation(other_list_id,member_email);
    perform set_config('request.jwt.claims',jsonb_build_object('sub',outsider_id,'email',outsider_email)::text,true);
    begin
        perform jsimplelist.cancel_list_invitation(list_id,invite_id);
        raise exception 'Outsider cancelled invitation';
    exception when insufficient_privilege then null; end;
    perform set_config('request.jwt.claims',jsonb_build_object('sub',owner_id,'email',owner_email)::text,true);
    perform jsimplelist.cancel_list_invitation(list_id,invite_id);
    perform jsimplelist.cancel_list_invitation(list_id,invite_id);
    if not exists(select 1 from jsimplelist.list_invitations i where i.id=invite_id and i.cancelled_at is not null) then raise exception 'Cancellation missing'; end if;
    if not exists(select 1 from jsimplelist.list_invitations i where i.id=other_invite_id and i.cancelled_at is null) then raise exception 'Other invitation affected'; end if;
    perform set_config('request.jwt.claims',jsonb_build_object('sub',member_id,'email',member_email)::text,true);
    begin
        perform jsimplelist.accept_list_invitation(invite_id);
        raise exception 'Cancelled invitation accepted' using errcode='XX000';
    exception when raise_exception then null; end;
    perform set_config('request.jwt.claims',jsonb_build_object('sub',owner_id,'email',owner_email)::text,true);
    invite_id := jsimplelist.replace_list_invitation(list_id,member_email);
    perform set_config('request.jwt.claims',jsonb_build_object('sub',member_id,'email',member_email)::text,true);
    perform jsimplelist.accept_list_invitation(invite_id);
    if not jsimplelist_private.is_active_list_member(list_id) then raise exception 'Membership missing'; end if;
    begin
        perform jsimplelist.remove_list_member(list_id,member_id);
        raise exception 'Member removed own membership through owner RPC';
    exception when insufficient_privilege then null; end;
    perform set_config('request.jwt.claims',jsonb_build_object('sub',owner_id,'email',owner_email)::text,true);
    begin
        perform jsimplelist.remove_list_member(list_id,owner_id);
        raise exception 'Owner removed';
    exception when insufficient_privilege then null; end;
    perform jsimplelist.remove_list_member(list_id,member_id);
    perform jsimplelist.remove_list_member(list_id,member_id);
    perform set_config('request.jwt.claims',jsonb_build_object('sub',member_id,'email',member_email)::text,true);
    if jsimplelist_private.is_active_list_member(list_id) then raise exception 'Removed member retains access'; end if;
    if jsimplelist_private.can_receive_list_broadcast('jsimplelist:list:'||list_id::text) then raise exception 'Removed member can authorise a new broadcast subscription'; end if;
    perform set_config('request.jwt.claims',jsonb_build_object('sub',owner_id,'email',owner_email)::text,true);
    invite_id := jsimplelist.replace_list_invitation(list_id,member_email);
    perform set_config('request.jwt.claims',jsonb_build_object('sub',member_id,'email',member_email)::text,true);
    perform jsimplelist.accept_list_invitation(invite_id);
    if not jsimplelist_private.is_active_list_member(list_id) then raise exception 'Reinvitation failed'; end if;
    if has_function_privilege('anon','jsimplelist.cancel_list_invitation(uuid,uuid)','EXECUTE') or has_function_privilege('anon','jsimplelist.remove_list_member(uuid,uuid)','EXECUTE') then raise exception 'Anonymous execution allowed'; end if;
end;
$$;
