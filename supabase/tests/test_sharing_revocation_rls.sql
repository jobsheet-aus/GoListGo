-- Exercise actual authenticated RLS, not merely privileged helper calls.
create temporary table revocation_fixture (
    owner_id uuid, member_id uuid, list_id uuid, other_list_id uuid,
    item_id uuid, other_item_id uuid, client_id uuid
);
insert into revocation_fixture select gen_random_uuid(), gen_random_uuid(),
    gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), gen_random_uuid();
insert into auth.users(id,email,email_confirmed_at)
select owner_id,owner_id::text||'@example.invalid',now() from revocation_fixture
union all select member_id,member_id::text||'@example.invalid',now() from revocation_fixture;
grant select on revocation_fixture to authenticated;
set local role authenticated;
do $$
declare
    f record;
    invitation uuid;
    other_invitation uuid;
    affected integer;
    denied boolean := false;
    owner_claims text;
    member_claims text;
begin
    select * into f from revocation_fixture;
    owner_claims := jsonb_build_object('sub',f.owner_id,'email',f.owner_id::text||'@example.invalid')::text;
    member_claims := jsonb_build_object('sub',f.member_id,'email',f.member_id::text||'@example.invalid')::text;
    perform set_config('request.jwt.claims',owner_claims,true);
    perform jsimplelist.create_online_list_atomic(f.list_id,'Protected','TODO',0,now(),now(),
        jsonb_build_array(jsonb_build_object('id',f.item_id,'description','Original','quantity',1,'completed',false,'position',0,'created_at',now(),'updated_at',now())),f.client_id);
    perform jsimplelist.create_online_list_atomic(f.other_list_id,'Unrelated','TODO',1,now(),now(),
        jsonb_build_array(jsonb_build_object('id',f.other_item_id,'description','Unrelated','quantity',1,'completed',false,'position',0,'created_at',now(),'updated_at',now())),f.client_id);
    invitation := jsimplelist.replace_list_invitation(f.list_id,f.member_id::text||'@example.invalid');
    other_invitation := jsimplelist.replace_list_invitation(f.other_list_id,f.member_id::text||'@example.invalid');
    perform set_config('request.jwt.claims',member_claims,true);
    perform jsimplelist.accept_list_invitation(invitation);
    perform jsimplelist.accept_list_invitation(other_invitation);
    if not exists(select 1 from jsimplelist.items where id=f.item_id) then raise exception 'Active member cannot read item'; end if;
    update jsimplelist.items set description='Member edit' where id=f.item_id;
    get diagnostics affected = row_count;
    if affected <> 1 then raise exception 'Active member cannot edit item'; end if;
    perform set_config('request.jwt.claims',owner_claims,true);
    perform jsimplelist.remove_list_member(f.list_id,f.member_id);
    perform set_config('request.jwt.claims',member_claims,true);
    if exists(select 1 from jsimplelist.items where id=f.item_id) then raise exception 'Revoked member can read item'; end if;
    update jsimplelist.items set description='Forbidden edit' where id=f.item_id;
    get diagnostics affected = row_count;
    if affected <> 0 then raise exception 'Revoked member can update item'; end if;
    begin
        insert into jsimplelist.items(id,list_id,description,quantity,completed,position,created_at,updated_at)
        values(gen_random_uuid(),f.list_id,'Forbidden insert',1,false,100,now(),now());
    exception when insufficient_privilege then denied := true;
    end;
    if not denied then raise exception 'Revoked member can insert item'; end if;
    if not exists(select 1 from jsimplelist.items where id=f.other_item_id) then raise exception 'Unrelated membership lost'; end if;
    perform set_config('request.jwt.claims',owner_claims,true);
    if not exists(select 1 from jsimplelist.items where id=f.item_id and description='Member edit') then raise exception 'Owner access or original contents lost'; end if;
    invitation := jsimplelist.replace_list_invitation(f.list_id,f.member_id::text||'@example.invalid');
    perform set_config('request.jwt.claims',member_claims,true);
    perform jsimplelist.accept_list_invitation(invitation);
    if not exists(select 1 from jsimplelist.items where id=f.item_id) then raise exception 'Reinvited member cannot read item'; end if;
end $$;
reset role;
