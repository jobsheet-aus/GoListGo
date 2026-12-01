-- Remove the obsolete public invitation creation path.
-- Production invitation delivery must use prepare_list_invitation().

drop function jsimplelist.replace_list_invitation(uuid, text);
