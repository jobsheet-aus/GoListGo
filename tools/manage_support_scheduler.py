"""Manage scheduled GoListGo support email delivery."""

import argparse
import json
import re
import secrets
import sys
from urllib.request import Request, urlopen
from urllib.error import HTTPError, URLError

from supabase_management import (
    CREDENTIALS_DIR,
    load_access_token,
    load_project_ref,
    execute_sql,
)


JOB_NAME = "golistgo-support-email"
SECRET_NAME = "SUPPORT_EMAIL_WORKER_SECRET"
SCHEDULE = "*/2 * * * *"


def load_worker_secret(project_ref):
    path = (
        CREDENTIALS_DIR
        / "Environment"
        / f"support-email-worker-{project_ref}.secret"
    )

    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)

        try:
            with path.open("x", encoding="utf-8") as file:
                file.write(secrets.token_hex(32) + "\n")
        except FileExistsError:
            pass

    value = path.read_text(encoding="utf-8").strip()

    if not re.fullmatch(r"[a-f0-9]{64}", value):
        raise RuntimeError("Invalid stored support worker secret")

    return value


def set_edge_secret(project_ref, access_token, value):
    endpoint = (
        "https://api.supabase.com/v1/projects/"
        f"{project_ref}/secrets"
    )

    request = Request(
        endpoint,
        data=json.dumps([
            {
                "name": SECRET_NAME,
                "value": value,
            }
        ]).encode("utf-8"),
        headers={
            "Authorization": f"Bearer {access_token}",
            "Content-Type": "application/json",
        },
        method="POST",
    )

    try:
        with urlopen(request, timeout=60) as response:
            if not 200 <= response.status < 300:
                raise RuntimeError(
                    "Could not configure Edge Function secret"
                )

    except HTTPError as exc:
        raise RuntimeError(
            f"Secret configuration failed: HTTP {exc.code}"
        ) from None

    except URLError:
        raise RuntimeError(
            "Could not contact Supabase secret management API"
        ) from None


def extension_status(query):
    return query("""
        select name, installed_version
        from pg_available_extensions
        where name in (
            'pg_cron',
            'pg_net',
            'supabase_vault'
        )
        order by name;
    """, read_only=True)


def relation_exists(query, relation):
    if not re.fullmatch(r"[a-z_]+\.[a-z_]+", relation):
        raise ValueError("Invalid database relation")

    rows = query(f"""
        select to_regclass('{relation}') is not null
            as available;
    """, read_only=True)

    return rows[0]["available"] is True


def status(query):
    print("\nDatabase extensions")

    extensions = extension_status(query)

    for row in extensions:
        version = row["installed_version"]

        print(
            f"  {row['name']}: "
            f"{version if version else 'not enabled'}"
        )

    print("\nScheduler")

    if relation_exists(query, "cron.job"):
        rows = query(f"""
            select jobid, jobname, schedule, active
            from cron.job
            where jobname = '{JOB_NAME}';
        """, read_only=True)

        if not rows:
            print("  Not configured")
        else:
            for row in rows:
                print(f"  Job: {row['jobname']}")
                print(f"  Schedule: {row['schedule']}")
                print(f"  Active: {row['active']}")

            if relation_exists(query, "cron.job_run_details"):
                history = query(f"""
                    select
                        r.start_time,
                        r.end_time,
                        r.status
                    from cron.job_run_details r
                    join cron.job j on j.jobid = r.jobid
                    where j.jobname = '{JOB_NAME}'
                    order by r.start_time desc
                    limit 5;
                """, read_only=True)

                for row in history:
                    print(
                        f"  {row['start_time']}: "
                        f"{row['status']}"
                    )
    else:
        print("  Cron extension not enabled")

    print("\nWorker credential")

    if relation_exists(query, "vault.secrets"):
        rows = query(f"""
            select exists (
                select 1
                from vault.secrets
                where name = '{SECRET_NAME}'
            ) as configured;
        """, read_only=True)

        print(
            "  Vault: "
            + (
                "configured"
                if rows[0]["configured"]
                else "not configured"
            )
        )

    print("\nSupport email queue")

    if not relation_exists(
        query,
        "jsimplelist_private.support_email_outbox",
    ):
        print("  Database migration not deployed")
        return

    rows = query("""
        select
            count(*) filter (
                where sent_at is null
                  and cancelled_at is null
            ) as pending,

            count(*) filter (
                where sent_at is null
                  and cancelled_at is null
                  and next_attempt_at <= clock_timestamp()
                  and (
                      claimed_until is null
                      or claimed_until <= clock_timestamp()
                  )
            ) as eligible,

            count(*) filter (
                where sent_at is not null
            ) as sent,

            count(*) filter (
                where cancelled_at is not null
            ) as cancelled

        from jsimplelist_private.support_email_outbox;
    """, read_only=True)

    for name, value in rows[0].items():
        print(f"  {name}: {value}")


def build_schedule_command(project_ref):
    if not re.fullmatch(r"[a-z0-9]{20}", project_ref):
        raise ValueError("Invalid project reference")

    endpoint = (
        f"https://{project_ref}.supabase.co/functions/v1/"
        "send-support-email-outbox"
    )

    return f"""
        select net.http_post(
            url := '{endpoint}',
            headers := jsonb_build_object(
                'Content-Type', 'application/json',
                'X-Worker-Secret', s.decrypted_secret
            ),
            body := '{{}}'::jsonb,
            timeout_milliseconds := 5000
        )
        from vault.decrypted_secrets s
        where s.name = '{SECRET_NAME}'
          and exists (
              select 1
              from jsimplelist_private.support_email_outbox o
              where o.sent_at is null
                and o.cancelled_at is null
                and (
                    o.claimed_until is null
                    or o.claimed_until <= clock_timestamp()
                )
                and (
                    o.next_attempt_at <= clock_timestamp()
                    or o.attempt_count >= 5
                    or o.created_at <=
                        clock_timestamp() - interval '24 hours'
                )
          );
    """.strip()


def disable(query):
    if not relation_exists(query, "cron.job"):
        print("Support scheduler is not configured")
        return

    query(f"""
        select cron.unschedule(jobid)
        from cron.job
        where jobname = '{JOB_NAME}';
    """)

    print("Support scheduler disabled")
    print("Correspondence and queued notifications retained")


def configure(query, project_ref, access_token):
    if not relation_exists(
        query,
        "jsimplelist_private.support_email_outbox",
    ):
        raise RuntimeError(
            "Deploy the support database migrations first"
        )

    available = {
        row["name"]
        for row in extension_status(query)
    }

    required = {
        "pg_cron",
        "pg_net",
        "supabase_vault",
    }

    missing = required - available

    if missing:
        raise RuntimeError(
            "Required extensions unavailable: "
            + ", ".join(sorted(missing))
        )

    worker_secret = load_worker_secret(project_ref)

    # Avoid invoking the worker while repairing credentials.
    disable(query)

    query("""
        create extension if not exists pg_cron;
        create extension if not exists pg_net;
        create extension if not exists supabase_vault;
    """)

    set_edge_secret(
        project_ref,
        access_token,
        worker_secret,
    )

    # The secret consists exclusively of validated hexadecimal
    # characters. Never display this statement or its response.
    query(f"""
        do $configure_worker$
        declare
            secret_id uuid;
        begin
            select id into secret_id
            from vault.secrets
            where name = '{SECRET_NAME}';

            if secret_id is null then
                perform vault.create_secret(
                    '{worker_secret}',
                    '{SECRET_NAME}',
                    'GoListGo support email worker credential'
                );
            else
                perform vault.update_secret(
                    secret_id,
                    '{worker_secret}'
                );
            end if;
        end;
        $configure_worker$;
    """)

    command = build_schedule_command(project_ref)

    query(f"""
        select cron.schedule(
            '{JOB_NAME}',
            '{SCHEDULE}',
            $support_delivery$
            {command}
            $support_delivery$
        );
    """)

    print("Support email scheduler configured")

    status(query)


def main():
    parser = argparse.ArgumentParser(
        description="Manage GoListGo support email scheduling"
    )

    parser.add_argument(
        "operation",
        choices=("status", "configure", "disable"),
    )

    args = parser.parse_args()

    try:
        project_ref = load_project_ref()
        access_token = load_access_token()

        def query(statement, *, read_only=False):
            try:
                return execute_sql(
                    project_ref,
                    access_token,
                    statement,
                    read_only=read_only,
                )
            except Exception:
                # Management API errors may contain submitted SQL.
                # Do not expose potentially sensitive statements.
                raise RuntimeError(
                    "Supabase database operation failed"
                ) from None

        print(f"Linked Supabase project: {project_ref}")

        if args.operation == "status":
            status(query)

        elif args.operation == "configure":
            configure(
                query,
                project_ref,
                access_token,
            )

        else:
            disable(query)

        return 0

    except (RuntimeError, ValueError, OSError) as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())