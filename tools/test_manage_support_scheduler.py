"""Regression tests for support email scheduler management."""

import io
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import Mock, patch

import manage_support_scheduler as scheduler


class SupportSchedulerTests(unittest.TestCase):

    def test_worker_secret_is_generated_and_reused(self):
        with tempfile.TemporaryDirectory() as directory:
            with patch.object(
                scheduler, "CREDENTIALS_DIR", Path(directory)
            ):
                project = "abcdefghijklmnopqrst"

                first = scheduler.load_worker_secret(project)
                second = scheduler.load_worker_secret(project)

                self.assertRegex(first, r"^[a-f0-9]{64}$")
                self.assertEqual(first, second)

    def test_worker_secrets_are_project_specific(self):
        with tempfile.TemporaryDirectory() as directory:
            with patch.object(
                scheduler, "CREDENTIALS_DIR", Path(directory)
            ):
                first = scheduler.load_worker_secret(
                    "abcdefghijklmnopqrst"
                )
                second = scheduler.load_worker_secret(
                    "bcdefghijklmnopqrstu"
                )

                self.assertNotEqual(first, second)

    def test_schedule_uses_linked_project(self):
        project = "abcdefghijklmnopqrst"
        command = scheduler.build_schedule_command(project)

        self.assertIn(
            f"https://{project}.supabase.co/functions/v1/"
            "send-support-email-outbox",
            command,
        )

    def test_schedule_resolves_secret_at_execution(self):
        command = scheduler.build_schedule_command(
            "abcdefghijklmnopqrst"
        )

        self.assertIn("vault.decrypted_secrets", command)
        self.assertIn("s.decrypted_secret", command)
        self.assertIn(scheduler.SECRET_NAME, command)
        self.assertIn("X-Worker-Secret", command)

    def test_schedule_only_invokes_worker_for_pending_jobs(self):
        command = scheduler.build_schedule_command(
            "abcdefghijklmnopqrst"
        )

        self.assertIn("and exists", command)
        self.assertIn("o.sent_at is null", command)
        self.assertIn("o.cancelled_at is null", command)
        self.assertIn("o.claimed_until", command)
        self.assertIn("o.next_attempt_at", command)

    def test_invalid_project_reference_is_rejected(self):
        with self.assertRaises(ValueError):
            scheduler.build_schedule_command(
                "invalid/project"
            )

    def test_configuration_requires_database_migration(self):
        query = Mock(return_value=[{"available": False}])

        with patch.object(
            scheduler, "load_worker_secret"
        ) as load_secret:
            with self.assertRaisesRegex(
                RuntimeError,
                "Deploy the support database migrations first",
            ):
                scheduler.configure(
                    query,
                    "abcdefghijklmnopqrst",
                    "test-token",
                )

            load_secret.assert_not_called()

    def test_disable_without_cron_is_harmless(self):
        query = Mock(return_value=[{"available": False}])

        with redirect_stdout(io.StringIO()):
            scheduler.disable(query)

        query.assert_called_once()

    def test_disable_only_removes_named_job(self):
        statements = []

        def query(statement, **kwargs):
            statements.append(statement)

            if "to_regclass" in statement:
                return [{"available": True}]

            return []

        with redirect_stdout(io.StringIO()):
            scheduler.disable(query)

        self.assertIn("cron.unschedule", statements[-1])
        self.assertIn(scheduler.JOB_NAME, statements[-1])
        self.assertNotIn("delete from", statements[-1].lower())
        self.assertNotIn("drop table", statements[-1].lower())

    def test_configuration_reuses_single_named_job(self):
        statements = []
        secret = "a" * 64

        def query(statement, **kwargs):
            statements.append(statement)

            if "to_regclass" in statement:
                return [{"available": True}]

            if "pg_available_extensions" in statement:
                return [
                    {"name": "pg_cron"},
                    {"name": "pg_net"},
                    {"name": "supabase_vault"},
                ]

            return []

        with (
            patch.object(
                scheduler,
                "load_worker_secret",
                return_value=secret,
            ),
            patch.object(
                scheduler, "set_edge_secret"
            ) as set_secret,
            patch.object(scheduler, "status"),
            redirect_stdout(io.StringIO()) as output,
        ):
            scheduler.configure(
                query,
                "abcdefghijklmnopqrst",
                "test-token",
            )

        set_secret.assert_called_once_with(
            "abcdefghijklmnopqrst",
            "test-token",
            secret,
            scheduler.SUPPORT,
        )

        scheduled = [
            statement
            for statement in statements
            if "cron.schedule(" in statement
        ]

        self.assertEqual(len(scheduled), 1)
        self.assertIn(scheduler.JOB_NAME, scheduled[0])
        self.assertNotIn(secret, scheduled[0])
        self.assertNotIn(secret, output.getvalue())

        vault_statements = [
            statement
            for statement in statements
            if "vault.create_secret(" in statement
        ]

        self.assertEqual(len(vault_statements), 1)
        self.assertIn(
            "vault.update_secret(",
            vault_statements[0],
        )



    def test_worker_credentials_are_independent(self):
        with tempfile.TemporaryDirectory() as directory:
            with patch.object(
                scheduler, "CREDENTIALS_DIR", Path(directory)
            ):
                project = "abcdefghijklmnopqrst"

                support = scheduler.load_worker_secret(
                    project, scheduler.SUPPORT
                )

                notifications = scheduler.load_worker_secret(
                    project, scheduler.NOTIFICATIONS
                )

                self.assertNotEqual(support, notifications)

                self.assertEqual(
                    support,
                    scheduler.load_worker_secret(project),
                )

                self.assertEqual(
                    notifications,
                    scheduler.load_worker_secret(
                        project, scheduler.NOTIFICATIONS
                    ),
                )

    def test_notification_schedule_uses_correct_queue(self):
        command = scheduler.build_schedule_command(
            "abcdefghijklmnopqrst",
            scheduler.NOTIFICATIONS,
        )

        self.assertIn(
            "/functions/v1/send-push-outbox",
            command,
        )

        self.assertIn(
            "jsimplelist.push_outbox",
            command,
        )

        self.assertIn(
            "NOTIFICATION_WORKER_SECRET",
            command,
        )

        self.assertNotIn(
            "support_email_outbox",
            command,
        )

        self.assertNotIn(
            "SUPPORT_EMAIL_WORKER_SECRET",
            command,
        )

        self.assertIn("o.sent_at is null", command)
        self.assertIn("o.cancelled_at is null", command)
        self.assertIn("o.claimed_until", command)
        self.assertIn("o.next_attempt_at", command)

    def test_notification_disable_preserves_support_job(self):
        statements = []

        def query(statement, **kwargs):
            statements.append(statement)

            if "to_regclass" in statement:
                return [{"available": True}]

            return []

        with redirect_stdout(io.StringIO()):
            scheduler.disable(
                query,
                scheduler.NOTIFICATIONS,
            )

        self.assertIn(
            scheduler.NOTIFICATIONS.job_name,
            statements[-1],
        )

        self.assertNotIn(
            scheduler.SUPPORT.job_name,
            statements[-1],
        )

        self.assertIn(
            "cron.unschedule",
            statements[-1],
        )

    def test_notification_configuration_requires_delivery_rpc(self):
        def query(statement, **kwargs):
            if "to_regclass" in statement:
                return [{"available": True}]

            if "to_regprocedure" in statement:
                return [{"available": False}]

            raise AssertionError(
                "Configuration proceeded without required RPC"
            )

        with patch.object(
            scheduler, "load_worker_secret"
        ) as load_secret:
            with self.assertRaisesRegex(
                RuntimeError,
                scheduler.NOTIFICATIONS.migration_error,
            ):
                scheduler.configure(
                    query,
                    "abcdefghijklmnopqrst",
                    "test-token",
                    scheduler.NOTIFICATIONS,
                )

            load_secret.assert_not_called()

    def test_notification_configuration_is_independent(self):
        statements = []
        secret = "b" * 64

        def query(statement, **kwargs):
            statements.append(statement)

            if (
                "to_regclass" in statement
                or "to_regprocedure" in statement
            ):
                return [{"available": True}]

            if "pg_available_extensions" in statement:
                return [
                    {"name": "pg_cron"},
                    {"name": "pg_net"},
                    {"name": "supabase_vault"},
                ]

            return []

        with (
            patch.object(
                scheduler,
                "load_worker_secret",
                return_value=secret,
            ),
            patch.object(
                scheduler,
                "set_edge_secret",
            ) as set_secret,
            patch.object(scheduler, "status"),
            redirect_stdout(io.StringIO()) as output,
        ):
            scheduler.configure(
                query,
                "abcdefghijklmnopqrst",
                "test-token",
                scheduler.NOTIFICATIONS,
            )

        set_secret.assert_called_once_with(
            "abcdefghijklmnopqrst",
            "test-token",
            secret,
            scheduler.NOTIFICATIONS,
        )

        scheduled = [
            statement
            for statement in statements
            if "cron.schedule(" in statement
        ]

        self.assertEqual(len(scheduled), 1)

        self.assertIn(
            scheduler.NOTIFICATIONS.job_name,
            scheduled[0],
        )

        self.assertNotIn(secret, scheduled[0])
        self.assertNotIn(secret, output.getvalue())

        self.assertNotIn(
            scheduler.SUPPORT.job_name,
            "\n".join(statements),
        )

        self.assertNotIn(
            scheduler.SUPPORT.secret_name,
            "\n".join(statements),
        )


if __name__ == "__main__":
    unittest.main()