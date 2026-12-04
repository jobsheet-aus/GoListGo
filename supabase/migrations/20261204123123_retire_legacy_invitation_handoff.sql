-- Retire the superseded invitation delivery and authentication subsystem.
-- Ordinary verified-email authentication is the sole authentication path.
-- Preserve authoritative invitations, memberships and account identities.

drop trigger list_invitations_cleanup_delivery
on jsimplelist.list_invitations;

drop function jsimplelist.cleanup_resolved_invitation_delivery();

drop function jsimplelist.claim_invitation_handoff_verification_attempt(
    uuid, integer
);

drop function jsimplelist.claim_invitation_handoff_verification_send(
    uuid, integer
);

drop function jsimplelist.classify_invitation_recipient(text);

drop table jsimplelist.invitation_delivery;