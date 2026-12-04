-- Verify that obsolete invitation authentication authority
-- cannot be reached after the coordinated retirement.

do $$
begin
    if to_regclass('jsimplelist.invitation_delivery') is not null then
        raise exception 'Legacy invitation delivery table remains';
    end if;

    if exists (
        select 1
        from pg_catalog.pg_proc p
        join pg_catalog.pg_namespace n
          on n.oid = p.pronamespace
        where n.nspname = 'jsimplelist'
          and p.proname in (
              'cleanup_resolved_invitation_delivery',
              'claim_invitation_handoff_verification_attempt',
              'claim_invitation_handoff_verification_send',
              'classify_invitation_recipient',
              'replace_list_invitation'
          )
    ) then
        raise exception 'Legacy invitation functions remain';
    end if;

    if exists (
        select 1
        from pg_catalog.pg_trigger
        where tgrelid = 'jsimplelist.list_invitations'::regclass
          and tgname = 'list_invitations_cleanup_delivery'
          and not tgisinternal
    ) then
        raise exception 'Legacy invitation cleanup trigger remains';
    end if;

    raise notice 'PASS: legacy invitation authentication retired';
end;
$$;