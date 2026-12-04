"""Create and verify a local GoListGo database backup."""

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
BACKUP_ROOT = ROOT / "backups" / "database"

CREDENTIALS_DIR = Path(
    os.environ.get(
        "GOLISTGO_CREDENTIALS_DIR",
        ROOT.parent / "Credentials" / "GoListGo",
    )
)

ENV_FILE = CREDENTIALS_DIR / "Environment" / ".env.local"


def load_connection():
    settings = {}

    for line in ENV_FILE.read_text(
        encoding="utf-8-sig"
    ).splitlines():
        line = line.strip()

        if not line or line.startswith("#") or "=" not in line:
            continue

        key, value = line.split("=", 1)
        settings[key.strip()] = value

    required = (
        "PGHOST",
        "PGPORT",
        "PGDATABASE",
        "PGUSER",
        "PGPASSWORD",
        "PGSSLMODE",
    )

    missing = [
        key for key in required
        if not settings.get(key)
    ]

    if missing:
        raise RuntimeError(
            "Missing connection settings: "
            + ", ".join(missing)
        )

    project_ref = (
        ROOT / "supabase" / ".temp" / "project-ref"
    ).read_text(encoding="utf-8").strip()

    if not re.fullmatch(r"[a-z0-9]{20}", project_ref):
        raise RuntimeError("Invalid linked project reference")

    username = settings["PGUSER"]
    hostname = settings["PGHOST"]

    session_connection = (
        username == f"postgres.{project_ref}"
        and hostname.endswith(".pooler.supabase.com")
    )

    direct_connection = (
        username == "postgres"
        and hostname == f"db.{project_ref}.supabase.co"
    )

    if not (session_connection or direct_connection):
        raise RuntimeError(
            "Database credentials do not match linked project"
        )

    if settings["PGPORT"] != "5432":
        raise RuntimeError(
            "Backup requires a direct or session connection"
        )

    if settings["PGSSLMODE"] not in (
        "require",
        "verify-ca",
        "verify-full",
    ):
        raise RuntimeError("Encrypted connection required")

    env = {
        key: value
        for key, value in os.environ.items()
        if not key.upper().startswith("PG")
    }

    env.update({
        key: value
        for key, value in settings.items()
        if key.startswith("PG")
    })

    env["PGCONNECT_TIMEOUT"] = "15"

    return project_ref, env


def require_tools():
    tools = (
        "pg_dump",
        "pg_restore",
        "psql",
        "git",
    )

    for tool in tools:
        if shutil.which(tool) is None:
            raise RuntimeError(f"Required tool not found: {tool}")


def run(command, env=None, capture=False):
    result = subprocess.run(
        command,
        cwd=ROOT,
        env=env,
        check=True,
        text=True,
        stdout=subprocess.PIPE if capture else None,
    )

    return result.stdout.strip() if capture else None


def sha256(path):
    digest = hashlib.sha256()

    with path.open("rb") as source:
        for chunk in iter(
            lambda: source.read(1024 * 1024),
            b"",
        ):
            digest.update(chunk)

    return digest.hexdigest()


def file_details(path):
    return {
        "bytes": path.stat().st_size,
        "sha256": sha256(path),
    }


def inspect_archive(archive):
    return run(
        ["pg_restore", "--list", str(archive)],
        capture=True,
    )


def verify_backup(directory):
    directory = Path(directory).resolve()

    manifest = json.loads(
        (directory / "manifest.json").read_text(
            encoding="utf-8"
        )
    )

    files = manifest["files"]

    if "database.dump" not in files:
        raise RuntimeError("Database archive missing from manifest")

    for name, expected in files.items():
        if Path(name).name != name:
            raise RuntimeError("Invalid manifest filename")

        path = directory / name

        if not path.is_file():
            raise RuntimeError(f"Backup file missing: {name}")

        if file_details(path) != expected:
            raise RuntimeError(
                f"Backup integrity check failed: {name}"
            )

    inspect_archive(directory / "database.dump")

    print(f"Backup integrity verified: {directory}")


def create_backup():
    require_tools()

    project_ref, env = load_connection()

    revision = run(
        ["git", "rev-parse", "HEAD"],
        capture=True,
    )

    server_version = run(
        [
            "psql",
            "-X",
            "-w",
            "-A",
            "-t",
            "-v",
            "ON_ERROR_STOP=1",
            "-c",
            "show server_version",
        ],
        env=env,
        capture=True,
    )

    dump_version = run(
        ["pg_dump", "--version"],
        capture=True,
    )

    created_at = datetime.now(timezone.utc)

    name = created_at.strftime(
        "%Y-%m-%d_%H%M%S_%fZ"
    )

    BACKUP_ROOT.mkdir(
        parents=True,
        exist_ok=True,
    )

    directory = BACKUP_ROOT / name
    directory.mkdir(exist_ok=False)

    incomplete = directory / "INCOMPLETE"
    incomplete.touch()

    archive = directory / "database.dump"
    contents = directory / "contents.txt"

    print(f"Linked project: {project_ref}", flush=True)
    print(f"Server version: {server_version}", flush=True)
    print(f"Backup directory: {directory}", flush=True)
    print("Exporting database...", flush=True)

    run(
        [
            "pg_dump",
            "--no-password",
            "--format=custom",
            "--file",
            str(archive),
        ],
        env=env,
    )

    if archive.stat().st_size == 0:
        raise RuntimeError("Database archive is empty")

    contents.write_text(
        inspect_archive(archive) + "\n",
        encoding="utf-8",
    )

    manifest = {
        "created_at_utc": created_at.isoformat(),
        "project_ref": project_ref,
        "database": env["PGDATABASE"],
        "server_version": server_version,
        "dump_version": dump_version,
        "git_revision": revision,
        "format": "postgresql-custom",
        "scope": "database",
        "files": {
            path.name: file_details(path)
            for path in (archive, contents)
        },
    }

    (directory / "manifest.json").write_text(
        json.dumps(manifest, indent=2) + "\n",
        encoding="utf-8",
    )

    verify_backup(directory)

    incomplete.unlink()

    print("Database backup completed")
    print(f"Archive size: {archive.stat().st_size:,} bytes")

    return directory


def main():
    parser = argparse.ArgumentParser(
        description=__doc__
    )

    parser.add_argument(
        "--verify",
        type=Path,
        metavar="DIRECTORY",
        help="Verify an existing backup",
    )

    args = parser.parse_args()

    try:
        if args.verify:
            verify_backup(args.verify)

            if (args.verify / "INCOMPLETE").exists():
                raise RuntimeError(
                    "Backup is marked incomplete"
                )
        else:
            create_backup()

    except (
        OSError,
        ValueError,
        KeyError,
        RuntimeError,
        subprocess.CalledProcessError,
    ) as error:
        print(
            f"Backup failed: {error}",
            file=sys.stderr,
        )
        return 1

    return 0


if __name__ == "__main__":
    sys.exit(main())