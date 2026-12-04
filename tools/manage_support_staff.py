"""Manage GoListGo support staff through privileged infrastructure access."""

import argparse
import re
import sys

from supabase_management import (
    load_access_token,
    load_project_ref,
    execute_sql,
)


def email_expression(email):
    cleaned = email.strip().lower()

    if (
        not cleaned
        or len(cleaned) > 254
        or not re.fullmatch(r"[^@\s]+@[^@\s]+\.[^@\s]+", cleaned)
        or any(ord(char) < 32 or ord(char) == 127 for char in cleaned)
    ):
        raise ValueError("A valid email address is required")

    # Encode user input rather than interpolating it into SQL syntax.
    encoded = cleaned.encode("utf-8").hex()

    return (
        f"pg_catalog.convert_from("
        f"pg_catalog.decode('{encoded}', 'hex'), 'UTF8')"
    )


def list_staff(query):
    rows = query("""
        select
            s.user_id,
            u.email,
            s.granted_at,
            u.email_confirmed_at is not null as verified
        from jsimplelist_private.support_staff s
        join auth.users u on u.id = s.user_id
        order by s.granted_at, s.user_id;
    """, read_only=True)

    if not isinstance(rows, list):
        raise RuntimeError("Unexpected staff listing response")

    if not rows:
        print("No support administrators configured")
        return

    for row in rows:
        verification = (
            "verified" if row["verified"] else "unverified"
        )

        print(row["email"] or "(no email address)")
        print(f"  Account: {row['user_id']}")
        print(f"  Granted: {row['granted_at']}")
        print(f"  Email:   {verification}")
        print()


def change_staff(query, operation, email):
    target_email = email_expression(email)

    if operation == "grant":
        mutation = """
            if not exists (
                select 1
                from auth.users u
                where u.id = target_id
                  and u.email_confirmed_at is not null
                  and nullif(trim(u.email), '') is not null
            ) then
                raise exception 'Verified account required';
            end if;

            insert into jsimplelist_private.support_staff (
                user_id
            )
            values (target_id)
            on conflict (user_id) do nothing;

            delete from jsimplelist_private.support_restrictions
            where user_id = target_id;
        """

    elif operation == "revoke":
        mutation = """
            delete from jsimplelist_private.support_staff
            where user_id = target_id;
        """

    else:
        raise ValueError("Unsupported administrative operation")

    query(f"""
        do $support_staff$
        declare
            target_id uuid;
        begin
            select u.id
            into strict target_id
            from auth.users u
            where lower(trim(u.email)) = {target_email};

            perform jsimplelist_private.lock_support_account(
                target_id
            );

            -- Revalidate the selected identity after obtaining the lock.
            perform 1
            from auth.users u
            where u.id = target_id
              and lower(trim(u.email)) = {target_email}
            for share;

            if not found then
                raise exception 'Account identity changed; retry';
            end if;

            {mutation}

        exception
            when no_data_found then
                raise exception 'Account not found';
            when too_many_rows then
                raise exception 'Email address matches multiple accounts';
        end;
        $support_staff$;
    """)

    if operation == "grant":
        print(f"Support administrator access granted: {email}")
    else:
        print(f"Support administrator access revoked: {email}")


def main():
    parser = argparse.ArgumentParser(
        description="Manage GoListGo support administrators"
    )

    commands = parser.add_subparsers(
        dest="operation",
        required=True,
    )

    commands.add_parser(
        "list",
        help="List current support administrators",
    )

    grant = commands.add_parser(
        "grant",
        help="Grant support administration to a verified account",
    )
    grant.add_argument("email")

    revoke = commands.add_parser(
        "revoke",
        help="Revoke support administration privileges",
    )
    revoke.add_argument("email")

    args = parser.parse_args()

    try:
        project_ref = load_project_ref()
        access_token = load_access_token()

        def query(statement, *, read_only=False):
            return execute_sql(
                project_ref,
                access_token,
                statement,
                read_only=read_only,
            )

        print(f"Linked Supabase project: {project_ref}")

        if args.operation == "list":
            list_staff(query)
        else:
            change_staff(
                query,
                args.operation,
                args.email,
            )
            list_staff(query)

        return 0

    except (RuntimeError, ValueError, OSError) as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())