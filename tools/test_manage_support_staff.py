"""Regression tests for support administrator management."""

import io
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

import manage_support_staff as staff
import supabase_management as management


class SupportStaffTests(unittest.TestCase):

    def test_load_access_token(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / ".env.local"

            path.write_text(
                "OTHER_SETTING=ignored\n"
                "SUPABASE_ACCESS_TOKEN=test-token\n",
                encoding="utf-8",
            )

            with patch.object(management, "CREDENTIALS_FILE", path):
                self.assertEqual(
                    staff.load_access_token(),
                    "test-token",
                )

    def test_missing_access_token(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / ".env.local"
            path.write_text("OTHER_SETTING=value\n")

            with patch.object(management, "CREDENTIALS_FILE", path):
                with self.assertRaises(RuntimeError):
                    staff.load_access_token()

    def test_load_linked_project(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "project-ref"
            project_ref = "abcdefghijklmnopqrst"

            path.write_text(project_ref + "\n")

            with patch.object(management, "PROJECT_REF_FILE", path):
                self.assertEqual(
                    staff.load_project_ref(),
                    project_ref,
                )

    def test_invalid_project_reference(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "project-ref"
            path.write_text("invalid/project")

            with patch.object(management, "PROJECT_REF_FILE", path):
                with self.assertRaises(RuntimeError):
                    staff.load_project_ref()

    def test_email_normalisation(self):
        email = "  Test@Example.invalid  "

        self.assertEqual(
            staff.email_expression(email),
            staff.email_expression("test@example.invalid"),
        )

    def test_email_is_encoded_for_sql(self):
        email = "o'connor@example.invalid"
        expression = staff.email_expression(email)

        self.assertNotIn(email, expression)
        self.assertIn(email.encode("utf-8").hex(), expression)

    def test_invalid_email_rejected(self):
        for email in (
            "",
            "missing-at-sign",
            "test@example",
            "test\n@example.invalid",
            "test@example.invalid\x00",
        ):
            with self.subTest(email=email):
                with self.assertRaises(ValueError):
                    staff.email_expression(email)

    def test_grant_uses_transactional_account_lock(self):
        statements = []

        def query(statement, **kwargs):
            statements.append(statement)

        with redirect_stdout(io.StringIO()):
            staff.change_staff(
                query, "grant", "test@example.invalid"
            )

        self.assertEqual(len(statements), 1)

        statement = statements[0]

        self.assertIn("lock_support_account", statement)
        self.assertIn("email_confirmed_at is not null", statement)
        self.assertIn("into strict target_id", statement)
        self.assertIn("for share", statement)
        self.assertIn(
            "insert into jsimplelist_private.support_staff",
            statement,
        )
        self.assertIn(
            "delete from jsimplelist_private.support_restrictions",
            statement,
        )
        self.assertIn("on conflict (user_id) do nothing", statement)

    def test_revoke_only_removes_staff_membership(self):
        statements = []

        def query(statement, **kwargs):
            statements.append(statement)

        with redirect_stdout(io.StringIO()):
            staff.change_staff(
                query, "revoke", "test@example.invalid"
            )

        self.assertEqual(len(statements), 1)

        statement = statements[0]

        self.assertIn("lock_support_account", statement)
        self.assertIn(
            "delete from jsimplelist_private.support_staff",
            statement,
        )
        self.assertNotIn("delete from auth.users", statement)
        self.assertNotIn("delete from jsimplelist_private.support_threads", statement)
        self.assertNotIn("delete from jsimplelist_private.support_messages", statement)

    def test_empty_staff_listing(self):
        def query(statement, *, read_only=False):
            self.assertTrue(read_only)
            return []

        output = io.StringIO()

        with redirect_stdout(output):
            staff.list_staff(query)

        self.assertIn(
            "No support administrators configured",
            output.getvalue(),
        )

    def test_failed_mutation_does_not_report_success(self):
        def query(statement, **kwargs):
            raise RuntimeError("Database request failed")

        output = io.StringIO()

        with redirect_stdout(output):
            with self.assertRaises(RuntimeError):
                staff.change_staff(
                    query, "grant", "test@example.invalid"
                )

        self.assertEqual(output.getvalue(), "")


if __name__ == "__main__":
    unittest.main()