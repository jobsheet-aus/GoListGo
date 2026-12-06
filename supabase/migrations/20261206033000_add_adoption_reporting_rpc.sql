-- Server-side RPC access to private adoption reporting.
-- Do not expose the reporting schema or enable database login.

create function jsimplelist.get_adoption_report(
    reporting_days integer
)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    select reporting.golistgo_adoption(reporting_days);
$$;

revoke all
on function jsimplelist.get_adoption_report(integer)
from public, anon, authenticated;

grant execute
on function jsimplelist.get_adoption_report(integer)
to service_role;
