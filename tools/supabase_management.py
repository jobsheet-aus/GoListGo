"""Shared privileged Supabase infrastructure access."""

import json
import os
from pathlib import Path
import re
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


ROOT = Path(__file__).resolve().parent.parent

CREDENTIALS_DIR = Path(
    os.environ.get(
        "GOLISTGO_CREDENTIALS_DIR",
        ROOT.parent / "Credentials" / "GoListGo",
    )
)

CREDENTIALS_FILE = CREDENTIALS_DIR / "Environment" / ".env.local"
PROJECT_REF_FILE = ROOT / "supabase" / ".temp" / "project-ref"


def load_access_token():
    if not CREDENTIALS_FILE.is_file():
        raise RuntimeError("Supabase credentials file not found")

    for line in CREDENTIALS_FILE.read_text(
        encoding="utf-8-sig"
    ).splitlines():
        name, separator, value = line.partition("=")

        if separator and name.strip() == "SUPABASE_ACCESS_TOKEN":
            token = value.strip().strip('"').strip("'")

            if token:
                return token

    raise RuntimeError("Supabase access token not found")


def load_project_ref():
    if not PROJECT_REF_FILE.is_file():
        raise RuntimeError("No locally linked Supabase project found")

    project_ref = PROJECT_REF_FILE.read_text(
        encoding="utf-8"
    ).strip()

    if not re.fullmatch(r"[a-z0-9]{20}", project_ref):
        raise RuntimeError("Invalid linked Supabase project reference")

    return project_ref


def execute_sql(project_ref, access_token, query, *, read_only=False):
    endpoint = (
        f"https://api.supabase.com/v1/projects/"
        f"{project_ref}/database/query"
    )

    request = Request(
        endpoint,
        data=json.dumps({
            "query": query,
            "read_only": read_only,
        }).encode("utf-8"),
        headers={
            "Authorization": f"Bearer {access_token}",
            "Content-Type": "application/json",
            "Accept": "application/json",
        },
        method="POST",
    )

    try:
        with urlopen(request, timeout=60) as response:
            return json.loads(response.read().decode("utf-8"))

    except HTTPError as exc:
        detail = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(
            f"Supabase returned HTTP {exc.code}: {detail}"
        ) from None

    except URLError as exc:
        raise RuntimeError(
            f"Unable to contact Supabase: {exc.reason}"
        ) from None
