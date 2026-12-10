/*
 * Notification delivery state is managed exclusively through
 * the claim, preparation and completion RPCs.
 */

revoke insert, update, delete, truncate
on table jsimplelist.push_outbox
from public, anon, authenticated, service_role;
